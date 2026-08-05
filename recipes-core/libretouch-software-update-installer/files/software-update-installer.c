/* SPDX-License-Identifier: GPL-2.0-only */
/*
 * Clean-room SoftwareUpdateInstaller for the SoundTouch update daemon.
 *
 * The daemon executes the first STU section, connects to TCP port 40015, and
 * provides the rest of the STU through length-prefixed protobuf messages.  We
 * request that stream in bounded chunks, validate every container CRC, erase
 * and write only the inactive kernel/rootfs pair, then stamp that kernel
 * "Linxt".  Bootloader and manufacturing partitions are never opened.
 */

#define _GNU_SOURCE
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <mtd/mtd-user.h>
#include <netinet/in.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/reboot.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <time.h>
#include <unistd.h>

#define IPC_PORT 40015
#define IPC_FRAME_MAX (64U * 1024U)
#define DATA_REQUEST_SIZE (16U * 1024U)
#define STU_GLOBAL_HEADER_SIZE 20U
#define STU_SECTION_HEADER_SIZE 292U
#define UPDATE_MAX_SIZE (256U * 1024U * 1024U)

#define ARRAY_SIZE(a) (sizeof(a) / sizeof((a)[0]))

struct bytes {
	const uint8_t *data;
	size_t len;
};

struct ipc {
	int fd;
	uint64_t next_sequence;
	uint32_t stream_size;
	uint32_t consumed;
	uint8_t response[IPC_FRAME_MAX];
	const uint8_t *available;
	size_t available_len;
	unsigned last_progress;
};

struct flash_writer {
	int fd;
	const char *path;
	struct mtd_info_user info;
	uint8_t *block;
	size_t fill;
	uint64_t next_offset;
	uint32_t crc;
	uint32_t expected_crc;
	uint32_t data_size;
	uint32_t received;
#ifdef LIBRETOUCH_INSTALLER_TEST
	int regular;
#endif
};

static uint32_t crc_table[256];

static void crc32_init(void)
{
	uint32_t i;

	for (i = 0; i < ARRAY_SIZE(crc_table); i++) {
		uint32_t c = i;
		unsigned bit;

		for (bit = 0; bit < 8; bit++)
			c = (c >> 1) ^ (0xedb88320U & (0U - (c & 1U)));
		crc_table[i] = c;
	}
}

static uint32_t crc32_update(uint32_t crc, const void *data, size_t len)
{
	const uint8_t *p = data;

	while (len--)
		crc = crc_table[(crc ^ *p++) & 0xffU] ^ (crc >> 8);
	return crc;
}

static uint32_t crc32_buf(const void *data, size_t len)
{
	return crc32_update(0xffffffffU, data, len) ^ 0xffffffffU;
}

static uint32_t get_be32(const void *ptr)
{
	const uint8_t *p = ptr;

	return ((uint32_t)p[0] << 24) | ((uint32_t)p[1] << 16) |
	       ((uint32_t)p[2] << 8) | p[3];
}

static void put_be32(void *ptr, uint32_t value)
{
	uint8_t *p = ptr;

	p[0] = value >> 24;
	p[1] = value >> 16;
	p[2] = value >> 8;
	p[3] = value;
}

static int write_all(int fd, const void *buf, size_t len)
{
	const uint8_t *p = buf;

	while (len) {
		ssize_t done = write(fd, p, len);

		if (done < 0) {
			if (errno == EINTR)
				continue;
			return -1;
		}
		if (done == 0) {
			errno = EIO;
			return -1;
		}
		p += done;
		len -= (size_t)done;
	}
	return 0;
}

static int pread_all(int fd, void *buf, size_t len, off_t offset)
{
	uint8_t *p = buf;

	while (len) {
		ssize_t done = pread(fd, p, len, offset);

		if (done < 0) {
			if (errno == EINTR)
				continue;
			return -1;
		}
		if (done == 0) {
			errno = EIO;
			return -1;
		}
		p += done;
		offset += done;
		len -= (size_t)done;
	}
	return 0;
}

static int pwrite_all(int fd, const void *buf, size_t len, off_t offset)
{
	const uint8_t *p = buf;

	while (len) {
		ssize_t done = pwrite(fd, p, len, offset);

		if (done < 0) {
			if (errno == EINTR)
				continue;
			return -1;
		}
		if (done == 0) {
			errno = EIO;
			return -1;
		}
		p += done;
		offset += done;
		len -= (size_t)done;
	}
	return 0;
}

static int read_all(int fd, void *buf, size_t len)
{
	uint8_t *p = buf;

	while (len) {
		ssize_t done = read(fd, p, len);

		if (done < 0) {
			if (errno == EINTR)
				continue;
			return -1;
		}
		if (done == 0) {
			errno = ECONNRESET;
			return -1;
		}
		p += done;
		len -= (size_t)done;
	}
	return 0;
}

static int sync_fd(int fd)
{
	if (!fsync(fd))
		return 0;
	/* Old mtdchar has no fsync file operation. O_SYNC already makes each
	 * erase/write synchronous, and the process calls sync() before reboot. */
	if (errno == EINVAL || errno == ENOTTY)
		return 0;
	return -1;
}

static int pb_put_varint(uint8_t *out, size_t cap, size_t *used,
			 uint64_t value)
{
	do {
		if (*used == cap) {
			errno = EMSGSIZE;
			return -1;
		}
		out[(*used)++] = (uint8_t)(value & 0x7fU) |
				(value >= 0x80U ? 0x80U : 0);
		value >>= 7;
	} while (value);
	return 0;
}

static int pb_put_key(uint8_t *out, size_t cap, size_t *used,
		      unsigned field, unsigned wire)
{
	return pb_put_varint(out, cap, used, ((uint64_t)field << 3) | wire);
}

static int pb_put_uint(uint8_t *out, size_t cap, size_t *used,
		       unsigned field, uint64_t value)
{
	return pb_put_key(out, cap, used, field, 0) ||
	       pb_put_varint(out, cap, used, value);
}

static int pb_put_bytes(uint8_t *out, size_t cap, size_t *used,
			unsigned field, const void *data, size_t len)
{
	if (pb_put_key(out, cap, used, field, 2) ||
	    pb_put_varint(out, cap, used, len))
		return -1;
	if (len > cap - *used) {
		errno = EMSGSIZE;
		return -1;
	}
	memcpy(out + *used, data, len);
	*used += len;
	return 0;
}

static int pb_get_varint(const uint8_t **cursor, const uint8_t *end,
			 uint64_t *value)
{
	uint64_t result = 0;
	unsigned shift;

	for (shift = 0; shift < 64; shift += 7) {
		uint8_t byte;

		if (*cursor == end)
			return -1;
		byte = *(*cursor)++;
		result |= (uint64_t)(byte & 0x7fU) << shift;
		if (!(byte & 0x80U)) {
			*value = result;
			return 0;
		}
	}
	return -1;
}

static int pb_find(const uint8_t *data, size_t len, unsigned wanted,
		   unsigned wanted_wire, uint64_t *number, struct bytes *bytes)
{
	const uint8_t *cursor = data;
	const uint8_t *end = data + len;

	while (cursor < end) {
		uint64_t key, value, size;
		unsigned field, wire;

		if (pb_get_varint(&cursor, end, &key))
			return -1;
		field = key >> 3;
		wire = key & 7;
		if (wire == 0) {
			if (pb_get_varint(&cursor, end, &value))
				return -1;
			if (field == wanted && wire == wanted_wire) {
				if (number)
					*number = value;
				return 0;
			}
		} else if (wire == 2) {
			if (pb_get_varint(&cursor, end, &size) ||
			    size > (uint64_t)(end - cursor))
				return -1;
			if (field == wanted && wire == wanted_wire) {
				if (bytes) {
					bytes->data = cursor;
					bytes->len = size;
				}
				return 0;
			}
			cursor += size;
		} else {
			return -1;
		}
	}
	return 1;
}

static int ipc_send_envelope(struct ipc *ipc, uint64_t kind, uint64_t id,
			     const uint8_t *inner, size_t inner_len,
			     const char *type, uint64_t sequence)
{
	uint8_t frame[256];
	size_t used = 4;

	if (pb_put_uint(frame, sizeof(frame), &used, 1, kind) ||
	    pb_put_uint(frame, sizeof(frame), &used, 2, 0) ||
	    pb_put_uint(frame, sizeof(frame), &used, 3, id) ||
	    pb_put_bytes(frame, sizeof(frame), &used, 6, inner, inner_len) ||
	    pb_put_uint(frame, sizeof(frame), &used, 7, sequence) ||
	    pb_put_bytes(frame, sizeof(frame), &used, 8, type, strlen(type)))
		return -1;
	put_be32(frame, used - 4);
	return write_all(ipc->fd, frame, used);
}

static int ipc_send_status(struct ipc *ipc, unsigned state, unsigned progress,
			   unsigned finalizes)
{
	uint8_t inner[24];
	size_t used = 0;

	if (pb_put_uint(inner, sizeof(inner), &used, 1, state) ||
	    pb_put_uint(inner, sizeof(inner), &used, 2, progress) ||
	    pb_put_uint(inner, sizeof(inner), &used, 3, finalizes))
		return -1;
	return ipc_send_envelope(ipc, 1, 1, inner, used,
				 "SoftwareUpdateStatus", ipc->next_sequence++);
}

static int ipc_read_frame(struct ipc *ipc, struct bytes *frame)
{
	uint8_t length[4];
	uint32_t size;

	if (read_all(ipc->fd, length, sizeof(length)))
		return -1;
	size = get_be32(length);
	if (size == 0 || size > sizeof(ipc->response)) {
		errno = EMSGSIZE;
		return -1;
	}
	if (read_all(ipc->fd, ipc->response, size))
		return -1;
	frame->data = ipc->response;
	frame->len = size;
	return 0;
}

static int bytes_equal_string(struct bytes value, const char *string)
{
	return value.len == strlen(string) &&
	       !memcmp(value.data, string, value.len);
}

static int ipc_read_start(struct ipc *ipc)
{
	struct bytes frame, inner, type;
	uint64_t kind, id, stream_size;

	if (ipc_read_frame(ipc, &frame) ||
	    pb_find(frame.data, frame.len, 1, 0, &kind, NULL) || kind != 1 ||
	    pb_find(frame.data, frame.len, 3, 0, &id, NULL) || id != 0 ||
	    pb_find(frame.data, frame.len, 6, 2, NULL, &inner) ||
	    pb_find(frame.data, frame.len, 8, 2, NULL, &type) ||
	    !bytes_equal_string(type, "SoftwareUpdateStart") ||
	    pb_find(inner.data, inner.len, 3, 0, &stream_size, NULL) ||
	    stream_size < STU_GLOBAL_HEADER_SIZE || stream_size > UPDATE_MAX_SIZE) {
		errno = EPROTO;
		return -1;
	}
	ipc->stream_size = stream_size;
	return 0;
}

static int ipc_request_data(struct ipc *ipc)
{
	uint8_t inner_request[16];
	size_t inner_len = 0;
	uint64_t sequence = ipc->next_sequence++;
	struct bytes frame, inner, type, data;
	uint64_t kind, id, response_sequence, count;
	uint32_t remaining = ipc->stream_size - ipc->consumed;
	uint32_t request = remaining < DATA_REQUEST_SIZE ? remaining : DATA_REQUEST_SIZE;

	if (!request) {
		errno = ENODATA;
		return -1;
	}
	if (pb_put_uint(inner_request, sizeof(inner_request), &inner_len, 1,
			request) ||
	    ipc_send_envelope(ipc, 2, 100, inner_request, inner_len,
			      "SoftwareUpdateDataRequest", sequence) ||
	    ipc_read_frame(ipc, &frame) ||
	    pb_find(frame.data, frame.len, 1, 0, &kind, NULL) || kind != 3 ||
	    pb_find(frame.data, frame.len, 3, 0, &id, NULL) || id != 100 ||
	    pb_find(frame.data, frame.len, 7, 0, &response_sequence, NULL) ||
	    response_sequence != sequence ||
	    pb_find(frame.data, frame.len, 8, 2, NULL, &type) ||
	    !bytes_equal_string(type, "SoftwareUpdateDataResponse") ||
	    pb_find(frame.data, frame.len, 6, 2, NULL, &inner) ||
	    pb_find(inner.data, inner.len, 1, 0, &count, NULL) ||
	    pb_find(inner.data, inner.len, 2, 2, NULL, &data) ||
	    count != data.len || count == 0 || count > request) {
		errno = EPROTO;
		return -1;
	}
	ipc->available = data.data;
	ipc->available_len = data.len;
	return 0;
}

static int ipc_stream_read(struct ipc *ipc, void *output, size_t len)
{
	uint8_t *out = output;

	if (len > ipc->stream_size - ipc->consumed) {
		errno = EPROTO;
		return -1;
	}
	while (len) {
		size_t take;
		unsigned progress;

		if (!ipc->available_len && ipc_request_data(ipc))
			return -1;
		take = len < ipc->available_len ? len : ipc->available_len;
		memcpy(out, ipc->available, take);
		out += take;
		len -= take;
		ipc->available += take;
		ipc->available_len -= take;
		ipc->consumed += take;

		progress = (unsigned)(((uint64_t)ipc->consumed * 100U) /
				      ipc->stream_size);
		if (progress > ipc->last_progress && progress < 100) {
			ipc->last_progress = progress;
			if (ipc_send_status(ipc, 2, progress, 1))
				return -1;
		}
	}
	return 0;
}

static int open_listener(void)
{
	struct sockaddr_in address = {
		.sin_family = AF_INET,
		.sin_port = htons(IPC_PORT),
		.sin_addr.s_addr = htonl(INADDR_ANY),
	};
	int fd, yes = 1;

	fd = socket(AF_INET, SOCK_STREAM, 0);
	if (fd < 0)
		return -1;
	if (setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &yes, sizeof(yes)) ||
	    bind(fd, (struct sockaddr *)&address, sizeof(address)) ||
	    listen(fd, 1)) {
		close(fd);
		return -1;
	}
	return fd;
}

static int find_target_slot(const char **kernel, const char **rootfs)
{
#ifdef LIBRETOUCH_INSTALLER_TEST
	*kernel = getenv("LIBRETOUCH_TEST_KERNEL");
	*rootfs = getenv("LIBRETOUCH_TEST_ROOTFS");
	if (*kernel && *rootfs)
		return 0;
#endif
	char cmdline[2048];
	ssize_t len;
	int fd = open("/proc/cmdline", O_RDONLY | O_CLOEXEC);

	if (fd < 0)
		return -1;
	len = read(fd, cmdline, sizeof(cmdline) - 1);
	close(fd);
	if (len < 0)
		return -1;
	cmdline[len] = '\0';

	if (strstr(cmdline, "ubi.mtd=8,") || strstr(cmdline, "ubi.mtd=8 ") ||
	    strstr(cmdline, "ubi.mtd=8\n")) {
		*kernel = "/dev/mtd7";
		*rootfs = "/dev/mtd9";
		return 0;
	}
	if (strstr(cmdline, "ubi.mtd=9,") || strstr(cmdline, "ubi.mtd=9 ") ||
	    strstr(cmdline, "ubi.mtd=9\n")) {
		*kernel = "/dev/mtd6";
		*rootfs = "/dev/mtd8";
		return 0;
	}
	errno = ENODEV;
	return -1;
}

static int block_is_bad(int fd, uint64_t offset)
{
#ifdef LIBRETOUCH_INSTALLER_TEST
	struct stat st;

	if (!fstat(fd, &st) && S_ISREG(st.st_mode))
		return 0;
#endif
	loff_t query = offset;
	int result = ioctl(fd, MEMGETBADBLOCK, &query);

	if (result < 0)
		return -1;
	return result != 0;
}

static int erase_good_blocks(struct flash_writer *writer)
{
	uint64_t offset;
	uint64_t capacity = 0;

	for (offset = 0; offset < writer->info.size;
	     offset += writer->info.erasesize) {
		struct erase_info_user erase;
		int bad = block_is_bad(writer->fd, offset);

		if (bad < 0)
			return -1;
		if (bad)
			continue;
#ifdef LIBRETOUCH_INSTALLER_TEST
		if (writer->regular) {
			memset(writer->block, 0xff, writer->info.erasesize);
			if (pwrite_all(writer->fd, writer->block,
				       writer->info.erasesize, offset))
				return -1;
			capacity += writer->info.erasesize;
			continue;
		}
#endif
		erase.start = offset;
		erase.length = writer->info.erasesize;
		if (ioctl(writer->fd, MEMERASE, &erase))
			return -1;
		capacity += writer->info.erasesize;
	}
	if (capacity < writer->data_size) {
		errno = ENOSPC;
		return -1;
	}
	return 0;
}

static int flash_writer_open(struct flash_writer *writer, const char *path,
			     uint32_t size, uint32_t expected_crc)
{
	memset(writer, 0, sizeof(*writer));
	writer->fd = -1;
	writer->path = path;
	writer->data_size = size;
	writer->expected_crc = expected_crc;
	writer->crc = 0xffffffffU;
	writer->fd = open(path, O_RDWR | O_SYNC | O_CLOEXEC);
	if (writer->fd < 0)
		goto fail;
#ifdef LIBRETOUCH_INSTALLER_TEST
	{
		struct stat st;

		if (!fstat(writer->fd, &st) && S_ISREG(st.st_mode)) {
			writer->regular = 1;
			writer->info.type = MTD_NANDFLASH;
			writer->info.size = st.st_size;
			writer->info.erasesize = 128U * 1024U;
			writer->info.writesize = 2048;
		} else if (ioctl(writer->fd, MEMGETINFO, &writer->info)) {
			goto fail;
		}
	}
#else
	if (ioctl(writer->fd, MEMGETINFO, &writer->info))
		goto fail;
#endif
	if ((writer->info.type != MTD_NANDFLASH &&
	     writer->info.type != MTD_MLCNANDFLASH) ||
	    !writer->info.erasesize || !writer->info.writesize ||
	    writer->info.erasesize % writer->info.writesize ||
	    size > writer->info.size) {
		errno = EINVAL;
		goto fail;
	}
	writer->block = malloc(writer->info.erasesize);
	if (!writer->block)
		goto fail;
	memset(writer->block, 0xff, writer->info.erasesize);
	if (erase_good_blocks(writer))
		goto fail;
	return 0;

fail:
	if (writer->fd >= 0)
		close(writer->fd);
	free(writer->block);
	writer->fd = -1;
	writer->block = NULL;
	return -1;
}

static int flash_writer_flush(struct flash_writer *writer)
{
	int bad;

	while (writer->next_offset < writer->info.size) {
		bad = block_is_bad(writer->fd, writer->next_offset);
		if (bad < 0)
			return -1;
		if (!bad)
			break;
		writer->next_offset += writer->info.erasesize;
	}
	if (writer->next_offset >= writer->info.size) {
		errno = ENOSPC;
		return -1;
	}
	if (pwrite_all(writer->fd, writer->block, writer->info.erasesize,
		       writer->next_offset))
		return -1;
	writer->next_offset += writer->info.erasesize;
	writer->fill = 0;
	memset(writer->block, 0xff, writer->info.erasesize);
	return 0;
}

static int flash_writer_feed(struct flash_writer *writer, const void *data,
			     size_t len)
{
	const uint8_t *p = data;

	if (len > writer->data_size - writer->received) {
		errno = EOVERFLOW;
		return -1;
	}
	writer->crc = crc32_update(writer->crc, data, len);
	writer->received += len;
	while (len) {
		size_t room = writer->info.erasesize - writer->fill;
		size_t take = len < room ? len : room;

		memcpy(writer->block + writer->fill, p, take);
		writer->fill += take;
		p += take;
		len -= take;
		if (writer->fill == writer->info.erasesize &&
		    flash_writer_flush(writer))
			return -1;
	}
	return 0;
}

static int flash_writer_finish(struct flash_writer *writer)
{
	uint32_t crc = writer->crc ^ 0xffffffffU;
	int result = 0;

	if (writer->received != writer->data_size || crc != writer->expected_crc) {
		errno = EBADMSG;
		result = -1;
	} else if (writer->fill && flash_writer_flush(writer)) {
		result = -1;
	} else if (sync_fd(writer->fd)) {
		result = -1;
	}
	if (writer->fd >= 0)
		close(writer->fd);
	free(writer->block);
	writer->fd = -1;
	writer->block = NULL;
	return result;
}

static int flash_section(struct ipc *ipc, const char *path, uint32_t size,
			 uint32_t expected_crc)
{
	struct flash_writer writer;
	uint8_t buffer[DATA_REQUEST_SIZE];
	uint32_t remaining = size;

	if (flash_writer_open(&writer, path, size, expected_crc))
		return -1;
	while (remaining) {
		size_t chunk = remaining < sizeof(buffer) ? remaining : sizeof(buffer);

		if (ipc_stream_read(ipc, buffer, chunk) ||
		    flash_writer_feed(&writer, buffer, chunk)) {
			int saved = errno;
			close(writer.fd);
			free(writer.block);
			errno = saved;
			return -1;
		}
		remaining -= chunk;
	}
	return flash_writer_finish(&writer);
}

static int stamp_kernel(const char *path)
{
	struct mtd_info_user info;
	struct erase_info_user erase = { .start = 0 };
	uint8_t *block;
	int fd, result = -1;

	fd = open(path, O_RDWR | O_SYNC | O_CLOEXEC);
	if (fd < 0)
		return -1;
	int regular = 0;
#ifdef LIBRETOUCH_INSTALLER_TEST
	{
		struct stat st;

		if (!fstat(fd, &st) && S_ISREG(st.st_mode)) {
			regular = 1;
			memset(&info, 0, sizeof(info));
			info.size = st.st_size;
			info.erasesize = 128U * 1024U;
		} else if (ioctl(fd, MEMGETINFO, &info)) {
			goto out;
		}
	}
#else
	if (ioctl(fd, MEMGETINFO, &info))
		goto out;
#endif
	if (!info.erasesize ||
	    block_is_bad(fd, 0) != 0) {
		if (!errno)
			errno = EIO;
		goto out;
	}
	block = malloc(info.erasesize);
	if (!block)
		goto out;
	if (pread_all(fd, block, info.erasesize, 0))
		goto free_out;
	if (get_be32(block) != 0x27051956U) {
		errno = EBADMSG;
		goto free_out;
	}
	memcpy(block + 0x20, "Linxt", 5);
	/* Keep the Linux header CRC as it is.  The bootloader restores the name
	 * to Linux in RAM before bootm validates the header, so recomputing the
	 * CRC for this temporary on-flash marker would make the restored header
	 * fail its own check. */

	erase.length = info.erasesize;
	if ((!regular && ioctl(fd, MEMERASE, &erase)) ||
	    pwrite_all(fd, block, info.erasesize, 0) || sync_fd(fd))
		goto free_out;
	result = 0;

free_out:
	free(block);
out:
	close(fd);
	return result;
}

static int copy_name(char *out, size_t out_size, const uint8_t *field,
		     size_t field_size)
{
	size_t len = strnlen((const char *)field, field_size);

	if (len == field_size || len >= out_size)
		return -1;
	memcpy(out, field, len);
	out[len] = '\0';
	return 0;
}

static int install_stream(struct ipc *ipc, const char *kernel,
			  const char *rootfs)
{
	uint8_t global[STU_GLOBAL_HEADER_SIZE];
	uint8_t section[STU_SECTION_HEADER_SIZE];
	int saw_kernel = 0, saw_rootfs = 0;

	if (ipc_stream_read(ipc, global, sizeof(global)))
		return -1;
	if (get_be32(global) != STU_GLOBAL_HEADER_SIZE ||
	    memcmp(global + 4, "BOSE", 4) ||
	    get_be32(global + 12) != STU_SECTION_HEADER_SIZE ||
	    get_be32(global + 16) != crc32_buf(global, 16) ||
	    get_be32(global + 8) < ipc->stream_size) {
		errno = EBADMSG;
		return -1;
	}

	while (ipc->consumed < ipc->stream_size) {
		char name[129];
		uint32_t type, size, duplicate_size, expected_crc, header_crc;
		const char *path;

		if (ipc_stream_read(ipc, section, sizeof(section)))
			return -1;
		type = get_be32(section);
		size = get_be32(section + 0x84);
		duplicate_size = get_be32(section + 0x88);
		expected_crc = get_be32(section + 0x118);
		header_crc = get_be32(section + 0x120);
		if (copy_name(name, sizeof(name), section + 4, 128) || type != 1 ||
		    size != duplicate_size || size > ipc->stream_size - ipc->consumed ||
		    header_crc != crc32_buf(section, 0x120)) {
			errno = EBADMSG;
			return -1;
		}

		if (!strcmp(name, "linuxPatched") && !saw_kernel && !saw_rootfs) {
			path = kernel;
			saw_kernel = 1;
		} else if (!strcmp(name, "ubi.img") && saw_kernel && !saw_rootfs) {
			path = rootfs;
			saw_rootfs = 1;
		} else {
			fprintf(stderr, "refusing unexpected STU section %s (type %u)\n",
				name, type);
			errno = EPERM;
			return -1;
		}

		fprintf(stderr, "writing validated section %s to %s (%u bytes)\n",
			name, path, size);
		if (flash_section(ipc, path, size, expected_crc))
			return -1;
	}
	if (!saw_kernel || !saw_rootfs || ipc->available_len) {
		errno = EBADMSG;
		return -1;
	}
	return stamp_kernel(kernel);
}

static void send_completion(struct ipc *ipc)
{
	static const struct {
		unsigned state, progress, finalizes;
	} statuses[] = {
		{ 2, 100, 1 },
		{ 3, 0, 1 }, { 3, 33, 1 }, { 3, 67, 1 }, { 3, 100, 1 },
		{ 4, 0, 1 }, { 4, 0, 0 }, { 4, 33, 0 }, { 4, 67, 0 },
		{ 4, 100, 0 }, { 5, 0, 0 },
	};
	size_t i;

	for (i = 0; i < ARRAY_SIZE(statuses); i++)
		if (ipc_send_status(ipc, statuses[i].state, statuses[i].progress,
				    statuses[i].finalizes))
			break;
}

int main(void)
{
	const char *kernel, *rootfs;
	struct ipc ipc = { .fd = -1, .next_sequence = 1 };
	struct timeval timeout = { .tv_sec = 90 };
	int listener = -1;
	int result = EXIT_FAILURE;

	crc32_init();
	signal(SIGPIPE, SIG_IGN);
	if (find_target_slot(&kernel, &rootfs)) {
		perror("cannot determine inactive update slot");
		goto out;
	}
	fprintf(stderr, "inactive update target: kernel %s, rootfs %s\n",
		kernel, rootfs);

	listener = open_listener();
	if (listener < 0) {
		perror("listen on software-update IPC port");
		goto out;
	}
	ipc.fd = accept4(listener, NULL, NULL, SOCK_CLOEXEC);
	if (ipc.fd < 0) {
		perror("accept software-update IPC connection");
		goto out;
	}
	close(listener);
	listener = -1;
	setsockopt(ipc.fd, SOL_SOCKET, SO_RCVTIMEO, &timeout, sizeof(timeout));
	setsockopt(ipc.fd, SOL_SOCKET, SO_SNDTIMEO, &timeout, sizeof(timeout));

	/* The daemon waits for the installer's initial IDLE status before it sends
	 * SoftwareUpdateStart.  Reversing these two messages deadlocks both peers. */
	if (ipc_send_status(&ipc, 1, 0, 0) || ipc_read_start(&ipc) ||
	    ipc_send_status(&ipc, 2, 0, 1)) {
		perror("software-update IPC handshake");
		goto out;
	}
	fprintf(stderr, "receiving %u-byte STU stream\n", ipc.stream_size);
	if (install_stream(&ipc, kernel, rootfs)) {
		perror("software update failed");
		goto out;
	}

	fprintf(stderr, "inactive slot written and marked Linxt; update complete\n");
	sync();
	send_completion(&ipc);
	result = EXIT_SUCCESS;
#ifndef LIBRETOUCH_INSTALLER_TEST
	sleep(1);
	if (reboot(RB_AUTOBOOT))
		perror("reboot");
#endif

out:
	if (ipc.fd >= 0)
		close(ipc.fd);
	if (listener >= 0)
		close(listener);
	return result;
}
