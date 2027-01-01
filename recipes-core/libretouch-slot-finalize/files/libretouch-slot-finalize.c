/* SPDX-License-Identifier: GPL-2.0-only */
/*
 * Try and commit a newly written slot by updating the kernel-slot signatures.
 *
 * The bootloader starts a slot marked "Linxt" at every reset and never changes
 * the mark.  So a new system first takes its own mark back ("begin"), which
 * makes every reset lead to the previous system, and commits itself once it is
 * known to work:
 *
 *                       running slot   other slot   next reset starts
 *   written by an update   Linxt         Linux       the new system
 *   begin                  Linub         Linux       the previous system
 *   commit                 Linux         Linpv       the new system
 *
 * This tool is intentionally limited to the Ping/Pong MTD layout. It discovers
 * partitions through /proc/mtd, identifies the running rootfs through
 * ubi.mtd=, and opens only NAND.Kernel-Ping and NAND.Kernel-Pong.
 */

#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <mtd/mtd-user.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <unistd.h>

#define ARRAY_SIZE(a) (sizeof(a) / sizeof((a)[0]))
#define UIMAGE_HEADER_SIZE 64U
#define UIMAGE_MAGIC 0x27051956U
#define UIMAGE_HCRC_OFFSET 4U
#define UIMAGE_NAME_OFFSET 32U
#define SLOT_SIGNATURE_SIZE 5U

#define SIG_LINUX "Linux"
#define SIG_NEXT "Linxt"
#define SIG_PREVIOUS "Linpv"
#define SIG_TRIAL "Linub"

enum slot_id {
	SLOT_UNKNOWN = -1,
	SLOT_PING,
	SLOT_PONG,
};

struct slot_layout {
	int kernel_ping;
	int kernel_pong;
	int rootfs_ping;
	int rootfs_pong;
};

struct slot_block {
	const char *name;
	char path[32];
	struct mtd_info_user info;
	uint8_t *data;
};

static uint32_t crc_table[256];

static void crc32_init(void)
{
	uint32_t i;

	for (i = 0; i < ARRAY_SIZE(crc_table); i++) {
		uint32_t value = i;
		unsigned int bit;

		for (bit = 0; bit < 8; bit++)
			value = (value >> 1) ^
				(0xedb88320U & (0U - (value & 1U)));
		crc_table[i] = value;
	}
}

static uint32_t crc32_buf(const void *data, size_t len)
{
	const uint8_t *cursor = data;
	uint32_t crc = 0xffffffffU;

	while (len--)
		crc = crc_table[(crc ^ *cursor++) & 0xffU] ^ (crc >> 8);
	return crc ^ 0xffffffffU;
}

static uint32_t get_be32(const void *data)
{
	const uint8_t *bytes = data;

	return ((uint32_t)bytes[0] << 24) | ((uint32_t)bytes[1] << 16) |
	       ((uint32_t)bytes[2] << 8) | bytes[3];
}

static void put_be32(void *data, uint32_t value)
{
	uint8_t *bytes = data;

	bytes[0] = value >> 24;
	bytes[1] = value >> 16;
	bytes[2] = value >> 8;
	bytes[3] = value;
}

static int pread_all(int fd, void *buffer, size_t len, off_t offset)
{
	uint8_t *cursor = buffer;

	while (len) {
		ssize_t done = pread(fd, cursor, len, offset);

		if (done < 0) {
			if (errno == EINTR)
				continue;
			return -1;
		}
		if (!done) {
			errno = EIO;
			return -1;
		}
		cursor += done;
		offset += done;
		len -= (size_t)done;
	}
	return 0;
}

static int pwrite_all(int fd, const void *buffer, size_t len, off_t offset)
{
	const uint8_t *cursor = buffer;

	while (len) {
		ssize_t done = pwrite(fd, cursor, len, offset);

		if (done < 0) {
			if (errno == EINTR)
				continue;
			return -1;
		}
		if (!done) {
			errno = EIO;
			return -1;
		}
		cursor += done;
		offset += done;
		len -= (size_t)done;
	}
	return 0;
}

static int check_first_block(int fd, const char *path)
{
	loff_t offset = 0;
	int result = ioctl(fd, MEMGETBADBLOCK, &offset);

	if (result < 0) {
		fprintf(stderr, "%s: MEMGETBADBLOCK: %s\n", path,
			strerror(errno));
		return -1;
	}
	if (result) {
		fprintf(stderr, "%s: first eraseblock is marked bad\n", path);
		errno = EIO;
		return -1;
	}
	return 0;
}

/* Return 1 for the complete Ping/Pong map, 0 when absent, and -1 if partial. */
static int read_slot_layout(struct slot_layout *layout)
{
	char line[256];
	FILE *stream;
	unsigned int found = 0;

	layout->kernel_ping = -1;
	layout->kernel_pong = -1;
	layout->rootfs_ping = -1;
	layout->rootfs_pong = -1;

	stream = fopen("/proc/mtd", "re");
	if (!stream)
		return -1;

	while (fgets(line, sizeof(line), stream)) {
		char name[128];
		int index;

		if (sscanf(line, "mtd%d: %*x %*x \"%127[^\"]\"",
			   &index, name) != 2)
			continue;
		if (!strcmp(name, "NAND.Kernel-Ping")) {
			layout->kernel_ping = index;
			found |= 1U << 0;
		} else if (!strcmp(name, "NAND.Kernel-Pong")) {
			layout->kernel_pong = index;
			found |= 1U << 1;
		} else if (!strcmp(name, "NAND.File-System-Ping")) {
			layout->rootfs_ping = index;
			found |= 1U << 2;
		} else if (!strcmp(name, "NAND.File-System-Pong")) {
			layout->rootfs_pong = index;
			found |= 1U << 3;
		}
	}

	if (ferror(stream)) {
		int saved_errno = errno ? errno : EIO;

		fclose(stream);
		errno = saved_errno;
		return -1;
	}
	fclose(stream);

	if (!found)
		return 0;
	if (found != 0x0fU) {
		fprintf(stderr, "partial Ping/Pong MTD layout; refusing to write\n");
		errno = EINVAL;
		return -1;
	}
	return 1;
}

static enum slot_id running_slot(const struct slot_layout *layout)
{
	char cmdline[4096];
	char *saveptr = NULL;
	char *token;
	FILE *stream;
	size_t len;

	stream = fopen("/proc/cmdline", "re");
	if (!stream)
		return SLOT_UNKNOWN;
	if (!fgets(cmdline, sizeof(cmdline), stream)) {
		fclose(stream);
		return SLOT_UNKNOWN;
	}
	fclose(stream);

	len = strlen(cmdline);
	if (len && cmdline[len - 1] == '\n')
		cmdline[len - 1] = '\0';

	for (token = strtok_r(cmdline, " \t", &saveptr); token;
	     token = strtok_r(NULL, " \t", &saveptr)) {
		char *value;
		char *end;
		long index;

		if (strncmp(token, "ubi.mtd=", 8))
			continue;
		value = token + 8;
		end = strchr(value, ',');
		if (end)
			*end = '\0';

		if (!strcmp(value, "NAND.File-System-Ping"))
			return SLOT_PING;
		if (!strcmp(value, "NAND.File-System-Pong"))
			return SLOT_PONG;

		errno = 0;
		index = strtol(value, &end, 10);
		if (errno || *value == '\0' || *end != '\0' || index < 0 ||
		    index > INT_MAX)
			return SLOT_UNKNOWN;
		if (index == layout->rootfs_ping)
			return SLOT_PING;
		if (index == layout->rootfs_pong)
			return SLOT_PONG;
		return SLOT_UNKNOWN;
	}
	return SLOT_UNKNOWN;
}

static int signature_known(const uint8_t *signature)
{
	static const char known[][SLOT_SIGNATURE_SIZE + 1] = {
		"Linux", "Linxt", "Linpv", "Linub", "Linem",
	};
	size_t i;

	for (i = 0; i < ARRAY_SIZE(known); i++)
		if (!memcmp(signature, known[i], SLOT_SIGNATURE_SIZE))
			return 1;
	return 0;
}

static int validate_header(const struct slot_block *slot)
{
	uint8_t header[UIMAGE_HEADER_SIZE];
	uint32_t expected;

	if (get_be32(slot->data) != UIMAGE_MAGIC) {
		fprintf(stderr, "%s: first eraseblock has no legacy uImage\n",
			slot->path);
		errno = EINVAL;
		return -1;
	}
	if (!signature_known(slot->data + UIMAGE_NAME_OFFSET)) {
		fprintf(stderr, "%s: unknown slot signature %.5s\n", slot->path,
			slot->data + UIMAGE_NAME_OFFSET);
		errno = EINVAL;
		return -1;
	}

	memcpy(header, slot->data, sizeof(header));
	expected = get_be32(header + UIMAGE_HCRC_OFFSET);
	put_be32(header + UIMAGE_HCRC_OFFSET, 0);
	memcpy(header + UIMAGE_NAME_OFFSET, SIG_LINUX, SLOT_SIGNATURE_SIZE);
	if (crc32_buf(header, sizeof(header)) != expected) {
		fprintf(stderr, "%s: invalid normalized uImage header CRC\n",
			slot->path);
		errno = EINVAL;
		return -1;
	}
	return 0;
}

static int read_slot(struct slot_block *slot, int mtd_index,
		     const char *name)
{
	int fd;

	slot->name = name;
	slot->data = NULL;
	if (snprintf(slot->path, sizeof(slot->path), "/dev/mtd%d", mtd_index) >=
	    (int)sizeof(slot->path)) {
		errno = ENAMETOOLONG;
		return -1;
	}

	fd = open(slot->path, O_RDONLY | O_CLOEXEC);
	if (fd < 0)
		return -1;
	if (ioctl(fd, MEMGETINFO, &slot->info) < 0) {
		fprintf(stderr, "%s: MEMGETINFO: %s\n", slot->path,
			strerror(errno));
		close(fd);
		return -1;
	}
	if (slot->info.erasesize < UIMAGE_HEADER_SIZE ||
	    slot->info.size < slot->info.erasesize) {
		fprintf(stderr, "%s: invalid MTD geometry\n", slot->path);
		close(fd);
		errno = EINVAL;
		return -1;
	}
	if (check_first_block(fd, slot->path)) {
		close(fd);
		return -1;
	}

	slot->data = malloc(slot->info.erasesize);
	if (!slot->data) {
		close(fd);
		return -1;
	}
	if (pread_all(fd, slot->data, slot->info.erasesize, 0)) {
		fprintf(stderr, "%s: read: %s\n", slot->path, strerror(errno));
		close(fd);
		return -1;
	}
	close(fd);

	return validate_header(slot);
}

static int sync_fd(int fd)
{
	if (!fsync(fd))
		return 0;
	/* Old mtdchar implementations have no fsync operation. */
	if (errno == EINVAL || errno == ENOTTY)
		return 0;
	return -1;
}

static int write_slot(struct slot_block *slot, const char *signature)
{
	struct erase_info_user erase = {
		.start = 0,
		.length = slot->info.erasesize,
	};
	struct mtd_info_user current_info;
	char old_signature[SLOT_SIGNATURE_SIZE + 1];
	uint8_t *verify = NULL;
	int fd = -1;
	int result = -1;

	if (!memcmp(slot->data + UIMAGE_NAME_OFFSET, signature,
		    SLOT_SIGNATURE_SIZE))
		return 0;

	memcpy(old_signature, slot->data + UIMAGE_NAME_OFFSET,
	       SLOT_SIGNATURE_SIZE);
	old_signature[SLOT_SIGNATURE_SIZE] = '\0';
	memcpy(slot->data + UIMAGE_NAME_OFFSET, signature, SLOT_SIGNATURE_SIZE);
	if (validate_header(slot))
		return -1;

	fd = open(slot->path, O_RDWR | O_SYNC | O_CLOEXEC);
	if (fd < 0)
		goto out;
	if (ioctl(fd, MEMGETINFO, &current_info) < 0 ||
	    current_info.erasesize != slot->info.erasesize ||
	    current_info.size != slot->info.size) {
		fprintf(stderr, "%s: MTD geometry changed; refusing to write\n",
			slot->path);
		errno = EIO;
		goto out;
	}
	if (check_first_block(fd, slot->path))
		goto out;
	if (ioctl(fd, MEMERASE, &erase) < 0) {
		fprintf(stderr, "%s: erase: %s\n", slot->path, strerror(errno));
		goto out;
	}
	if (pwrite_all(fd, slot->data, slot->info.erasesize, 0)) {
		fprintf(stderr, "%s: write: %s\n", slot->path, strerror(errno));
		goto out;
	}
	if (sync_fd(fd)) {
		fprintf(stderr, "%s: sync: %s\n", slot->path, strerror(errno));
		goto out;
	}
	sync();

	verify = malloc(slot->info.erasesize);
	if (!verify)
		goto out;
	if (pread_all(fd, verify, slot->info.erasesize, 0)) {
		fprintf(stderr, "%s: verify read: %s\n", slot->path,
			strerror(errno));
		goto out;
	}
	if (memcmp(verify, slot->data, slot->info.erasesize)) {
		fprintf(stderr, "%s: verify mismatch\n", slot->path);
		errno = EIO;
		goto out;
	}

	printf("%s: %s -> %.5s\n", slot->name, old_signature, signature);
	result = 0;
out:
	if (fd >= 0)
		close(fd);
	free(verify);
	return result;
}

static int signature_is(const struct slot_block *slot, const char *signature)
{
	return !memcmp(slot->data + UIMAGE_NAME_OFFSET, signature,
		       SLOT_SIGNATURE_SIZE);
}

/* Commit the running slot.  Always write Ping before Pong: that order stays
 * power-safe if the sequence is interrupted between the two writes. */
static int commit(struct slot_block *ping, struct slot_block *pong,
		  enum slot_id current)
{
	if (current == SLOT_PING) {
		if (write_slot(ping, SIG_LINUX))
			return -1;
		if (signature_is(pong, SIG_LINUX) &&
		    write_slot(pong, SIG_PREVIOUS))
			return -1;
	} else {
		if (signature_is(ping, SIG_LINUX) &&
		    write_slot(ping, SIG_PREVIOUS))
			return -1;
		if (write_slot(pong, SIG_LINUX))
			return -1;
	}
	return 0;
}

int main(int argc, char **argv)
{
	const char *command = argc == 2 ? argv[1] : "";
	struct slot_layout layout;
	struct slot_block ping = { 0 };
	struct slot_block pong = { 0 };
	struct slot_block *running;
	struct slot_block *other;
	enum slot_id current;
	int have_layout;
	int committed;
	int trial;
	int result = EXIT_FAILURE;

	if (strcmp(command, "begin") && strcmp(command, "commit") &&
	    strcmp(command, "state")) {
		fprintf(stderr, "usage: %s begin|commit|state\n", argv[0]);
		return EXIT_FAILURE;
	}

	crc32_init();
	have_layout = read_slot_layout(&layout);
	if (have_layout < 0) {
		perror("cannot inspect /proc/mtd");
		return EXIT_FAILURE;
	}
	current = have_layout ? running_slot(&layout) : SLOT_UNKNOWN;
	if (current == SLOT_UNKNOWN) {
		/* Not started from flash: there is nothing to try or commit. */
		printf("committed\n");
		return EXIT_SUCCESS;
	}

	if (read_slot(&ping, layout.kernel_ping, "Ping")) {
		perror("cannot read Ping kernel slot");
		goto out;
	}
	if (read_slot(&pong, layout.kernel_pong, "Pong")) {
		perror("cannot read Pong kernel slot");
		goto out;
	}
	running = current == SLOT_PING ? &ping : &pong;
	other = current == SLOT_PING ? &pong : &ping;

	/* A slot marked as the previous one was started by hand from the
	 * bootloader.  That is no reason to make it the current one. */
	committed = signature_is(running, SIG_LINUX) ||
		    (signature_is(running, SIG_PREVIOUS) &&
		     signature_is(other, SIG_LINUX));
	/* Only with the other slot marked "Linux" does a reset lead there. */
	trial = signature_is(running, SIG_TRIAL) &&
		signature_is(other, SIG_LINUX);

	if (!strcmp(command, "begin")) {
		if (signature_is(running, SIG_NEXT) &&
		    signature_is(other, SIG_LINUX) &&
		    write_slot(running, SIG_TRIAL))
			goto out;
	} else if (!strcmp(command, "commit")) {
		if (!committed && commit(&ping, &pong, current))
			goto out;
	} else {
		printf("%s\n", committed ? "committed" :
				trial ? "trial" : "uncommitted");
	}
	result = EXIT_SUCCESS;
out:
	free(ping.data);
	free(pong.data);
	return result;
}
