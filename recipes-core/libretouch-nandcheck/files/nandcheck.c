/* SPDX-License-Identifier: MIT */
/*
 * nandcheck - per-eraseblock bit-flip census for the AM335x NAND.
 *
 * U-Boot's "nand: bit-flip corrected @data=NNN" lines say a bit was corrected
 * but not how close the block is to running out of ECC, which is the number
 * that actually matters.  The NAND is BCH8: eight correctable bits per 512-byte
 * ECC step.  A block with 18 flips spread over its 256 steps is healthy; a
 * block with 7 flips inside one step is one flip from unrecoverable.
 *
 * The MEMREAD ioctl reports both figures per read, so this walks each partition
 * one eraseblock at a time and records the worst single ECC step in each.  It
 * only ever reads -- diagnosing the flash should not require writing to it, and
 * refreshing a block is a separate, deliberate decision for the operator.
 */

#define _GNU_SOURCE
#include <ctype.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <getopt.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <unistd.h>

#include <mtd/mtd-user.h>

#define MAX_ECC_STRENGTH 64

struct blockstat {
	uint32_t worst;		/* highest max_bitflips seen in one block */
	uint64_t offset;
};

struct devstat {
	unsigned long long blocks, good, bad;
	unsigned long long uncorrectable;
	unsigned long long corrected;	/* total corrected bits */
	unsigned long long hist[MAX_ECC_STRENGTH + 2];
	struct blockstat worst;
	unsigned ecc_strength;	/* in the total, the strongest ECC seen */
};

static int verbose;
static int warn_at = -1;	/* -1: derive from ecc_strength */
static unsigned refresh_needed;	/* partitions the summary should name */
static char refresh_list[16][256];

static int sysfs_read(const char *mtd, const char *attr, char *out, size_t len)
{
	char path[256];
	FILE *f;

	snprintf(path, sizeof(path), "/sys/class/mtd/%s/%s", mtd, attr);
	f = fopen(path, "r");
	if (!f)
		return -1;
	if (!fgets(out, len, f)) {
		fclose(f);
		return -1;
	}
	fclose(f);
	out[strcspn(out, "\n")] = '\0';
	return 0;
}

static unsigned sysfs_read_uint(const char *mtd, const char *attr, unsigned def)
{
	char buf[64];

	if (sysfs_read(mtd, attr, buf, sizeof(buf)) < 0)
		return def;
	return (unsigned)strtoul(buf, NULL, 0);
}

/*
 * UBI rewrites a PEB itself once a read comes back -EUCLEAN, so a UBI-backed
 * partition repairs its own bit-flips and needs no manual refresh.  Ask the
 * running system rather than guessing from the partition label.
 */
static int is_ubi_backed(const char *mtdname)
{
	unsigned want = (unsigned)strtoul(mtdname + 3, NULL, 10);
	struct dirent *de;
	DIR *d;
	int found = 0;

	d = opendir("/sys/class/ubi");
	if (!d)
		return 0;
	while ((de = readdir(d))) {
		char attr[sizeof(de->d_name) + 32], buf[64];
		FILE *f;

		/* ubiN is a device; ubiN_M is a volume on it */
		if (strncmp(de->d_name, "ubi", 3) || strchr(de->d_name, '_'))
			continue;
		snprintf(attr, sizeof(attr), "/sys/class/ubi/%s/mtd_num",
			 de->d_name);
		f = fopen(attr, "r");
		if (!f)
			continue;
		if (fgets(buf, sizeof(buf), f) &&
		    (unsigned)strtoul(buf, NULL, 10) == want)
			found = 1;
		fclose(f);
		if (found)
			break;
	}
	closedir(d);
	return found;
}

/* SPL and U-Boot are rewritable, but this project leaves them alone for now. */
static int is_bootloader(const char *label)
{
	return strstr(label, "SPL") || strstr(label, "U-Boot");
}

/*
 * Say what should be done about a partition, once, at the end of its scan.
 * A refresh means reading the partition out, verifying it, erasing and writing
 * it back: the flips are in the stored charge, so rewriting clears them and
 * restores full ECC headroom.  This tool never does that itself.
 */
static void recommend(const char *mtdname, const char *label,
		      const struct devstat *st, unsigned ecc_strength)
{
	unsigned worst = st->worst.worst;
	unsigned mandate;

	if (st->uncorrectable) {
		printf("    >> ACTION REQUIRED: %llu block(s) are past correction and have\n"
		       "       already lost data.  A refresh cannot recover them -- this\n"
		       "       partition needs rewriting from a known-good source image.\n",
		       st->uncorrectable);
	} else {
		/* Two bits of headroom left is where waiting stops being safe. */
		mandate = ecc_strength > 2 ? ecc_strength - 2 : ecc_strength;
		if (worst < mandate) {
			if (worst)
				printf("    -- no action needed: %u of %u bits used in the worst step,\n"
				       "       %u bits of headroom remain.\n",
				       worst, ecc_strength, ecc_strength - worst);
			return;
		}
		printf("    >> ACTION REQUIRED: refresh this partition.  The worst ECC step is\n"
		       "       at %u of %u bits, leaving %u bit(s) of headroom before data is\n"
		       "       lost.  Rewriting the partition restores it to zero.\n",
		       worst, ecc_strength, ecc_strength - worst);
	}

	if (is_ubi_backed(mtdname)) {
		printf("       This partition is attached to UBI, which rewrites a block by\n"
		       "       itself when a read reports bit-flips.  Flips persisting here\n"
		       "       mean scrubbing is not keeping up; check the kernel log for\n"
		       "       'ubi: fixable bit-flip' before rewriting anything by hand.\n");
	} else if (is_bootloader(label)) {
		printf("       This is a bootloader partition.  It CAN be rewritten, but the\n"
		       "       project leaves SPL and U-Boot alone until our own MLO/U-Boot\n"
		       "       and the USB-RNDIS recovery path are verified working.  Weigh\n"
		       "       that against the headroom above before deciding.\n");
	} else {
		printf("       Back the partition up with nanddump and verify the copy before\n"
		       "       erasing anything.\n");
	}

	printf("       NOTHING IS WRITTEN BY THIS TOOL.  Flashing needs the device\n"
	       "       owner's explicit approval, per partition, every time.\n");

	if (refresh_needed < sizeof(refresh_list) / sizeof(refresh_list[0]))
		snprintf(refresh_list[refresh_needed], sizeof(refresh_list[0]),
			 "%s (%s): worst step %u of %u%s", mtdname, label,
			 worst, ecc_strength,
			 st->uncorrectable ? ", DATA ALREADY LOST" : "");
	refresh_needed++;
}

/*
 * One MEMREAD over a whole eraseblock.  mtdchar takes the maximum of the
 * per-page max_bitflips, so max_bitflips comes back as the worst ECC step
 * anywhere in the block.  EUCLEAN and EBADMSG are results, not failures: the
 * kernel fills in the statistics before returning either.
 */
static int read_block(int fd, uint64_t offset, size_t len, uint8_t *buf,
		      struct mtd_read_req *req)
{
	memset(req, 0, sizeof(*req));
	req->start = offset;
	req->len = len;
	req->usr_data = (uint64_t)(uintptr_t)buf;
	req->mode = MTD_OPS_PLACE_OOB;

	if (ioctl(fd, MEMREAD, req) == 0)
		return 0;
	if (errno == EUCLEAN || errno == EBADMSG)
		return 0;
	return -1;
}

static int scan_dev(const char *mtdname, struct devstat *tot)
{
	char devpath[64], label[128];
	struct mtd_info_user info;
	struct devstat st;
	unsigned ecc_strength, threshold;
	uint8_t *buf;
	uint64_t off;
	int fd, rc = 0;

	snprintf(devpath, sizeof(devpath), "/dev/%s", mtdname);
	fd = open(devpath, O_RDONLY);
	if (fd < 0) {
		fprintf(stderr, "%s: %s\n", devpath, strerror(errno));
		return -1;
	}

	if (ioctl(fd, MEMGETINFO, &info) < 0) {
		fprintf(stderr, "%s: MEMGETINFO: %s\n", devpath, strerror(errno));
		close(fd);
		return -1;
	}

	if (info.type != MTD_NANDFLASH && info.type != MTD_MLCNANDFLASH) {
		close(fd);
		return 0;	/* not NAND, nothing to correct */
	}

	if (sysfs_read(mtdname, "name", label, sizeof(label)) < 0)
		snprintf(label, sizeof(label), "%s", mtdname);
	ecc_strength = sysfs_read_uint(mtdname, "ecc_strength", 0);
	if (ecc_strength == 0 || ecc_strength > MAX_ECC_STRENGTH) {
		printf("%-6s %-24s no ECC reported, skipped\n", mtdname, label);
		close(fd);
		return 0;
	}

	/* Warn from three bits of headroom left, unless told otherwise. */
	threshold = warn_at >= 0 ? (unsigned)warn_at
				 : (ecc_strength > 3 ? ecc_strength - 3 : 1);

	buf = malloc(info.erasesize);
	if (!buf) {
		fprintf(stderr, "out of memory for a %u-byte block buffer\n",
			info.erasesize);
		close(fd);
		return -1;
	}

	memset(&st, 0, sizeof(st));

	printf("=== %s  %s ===\n", mtdname, label);
	printf("    %u KiB, %u blocks of %u KiB, %u byte pages, ECC %u bits per %u byte step\n",
	       info.size >> 10, info.size / info.erasesize, info.erasesize >> 10,
	       info.writesize, ecc_strength,
	       sysfs_read_uint(mtdname, "ecc_step_size", 512));

	for (off = 0; off < info.size; off += info.erasesize) {
		struct mtd_read_req req;
		loff_t bboff = off;
		int bad;

		st.blocks++;

		bad = ioctl(fd, MEMGETBADBLOCK, &bboff);
		if (bad > 0) {
			st.bad++;
			printf("    block %4llu @ 0x%08llx  BAD BLOCK\n",
			       (unsigned long long)(off / info.erasesize),
			       (unsigned long long)off);
			continue;
		}

		if (read_block(fd, off, info.erasesize, buf, &req) < 0) {
			fprintf(stderr, "    block %4llu @ 0x%08llx  read failed: %s\n",
				(unsigned long long)(off / info.erasesize),
				(unsigned long long)off, strerror(errno));
			rc = -1;
			continue;
		}

		st.good++;
		st.corrected += req.ecc_stats.corrected_bitflips;
		st.uncorrectable += req.ecc_stats.uncorrectable_errors;

		if (req.ecc_stats.max_bitflips <= MAX_ECC_STRENGTH)
			st.hist[req.ecc_stats.max_bitflips]++;
		else
			st.hist[MAX_ECC_STRENGTH + 1]++;

		if (req.ecc_stats.max_bitflips > st.worst.worst) {
			st.worst.worst = req.ecc_stats.max_bitflips;
			st.worst.offset = off;
		}

		if (req.ecc_stats.uncorrectable_errors ||
		    req.ecc_stats.max_bitflips >= threshold ||
		    (verbose && req.ecc_stats.corrected_bitflips)) {
			printf("    block %4llu @ 0x%08llx  worst step %u/%u, %u bits corrected%s\n",
			       (unsigned long long)(off / info.erasesize),
			       (unsigned long long)off,
			       req.ecc_stats.max_bitflips, ecc_strength,
			       req.ecc_stats.corrected_bitflips,
			       req.ecc_stats.uncorrectable_errors ?
					"  *** UNCORRECTABLE ***" : "");
		}
	}

	printf("    %llu blocks: %llu readable, %llu bad, %llu corrected bits total\n",
	       st.blocks, st.good, st.bad, st.corrected);
	if (st.uncorrectable)
		printf("    *** %llu uncorrectable ECC errors -- this partition has lost data ***\n",
		       st.uncorrectable);
	printf("    worst ECC step: %u of %u bits", st.worst.worst, ecc_strength);
	if (st.worst.worst)
		printf(" (block %llu @ 0x%08llx)",
		       (unsigned long long)(st.worst.offset / info.erasesize),
		       (unsigned long long)st.worst.offset);
	printf("\n    blocks by worst step:");
	for (unsigned i = 0; i <= ecc_strength; i++)
		if (st.hist[i])
			printf("  %u:%llu", i, st.hist[i]);
	printf("\n");

	recommend(mtdname, label, &st, ecc_strength);
	printf("\n");

	tot->blocks += st.blocks;
	tot->good += st.good;
	tot->bad += st.bad;
	tot->corrected += st.corrected;
	tot->uncorrectable += st.uncorrectable;
	if (st.worst.worst > tot->worst.worst)
		tot->worst.worst = st.worst.worst;
	if (ecc_strength > tot->ecc_strength)
		tot->ecc_strength = ecc_strength;
	for (unsigned i = 0; i <= ecc_strength + 1; i++)
		tot->hist[i] += st.hist[i];

	free(buf);
	close(fd);
	return rc;
}

static int name_cmp(const void *a, const void *b)
{
	return atoi(*(const char **)a + 3) - atoi(*(const char **)b + 3);
}

static int scan_all(struct devstat *tot)
{
	char *names[256];
	unsigned n = 0;
	struct dirent *de;
	DIR *d;
	int rc = 0;

	d = opendir("/sys/class/mtd");
	if (!d) {
		fprintf(stderr, "/sys/class/mtd: %s (is MTD built in?)\n",
			strerror(errno));
		return -1;
	}
	while ((de = readdir(d)) && n < 256) {
		/* mtdNro are the read-only aliases of the same partitions */
		if (strncmp(de->d_name, "mtd", 3) || !isdigit((unsigned char)de->d_name[3]))
			continue;
		if (strstr(de->d_name, "ro"))
			continue;
		names[n++] = strdup(de->d_name);
	}
	closedir(d);

	qsort(names, n, sizeof(names[0]), name_cmp);
	for (unsigned i = 0; i < n; i++) {
		if (scan_dev(names[i], tot) < 0)
			rc = -1;
		free(names[i]);
	}
	return rc;
}

static void usage(const char *argv0)
{
	fprintf(stderr,
		"usage: %s [-v] [-w bits] [mtdN ...]\n"
		"  -v       list every block that needed any correction\n"
		"  -w bits  report blocks whose worst ECC step reaches this many\n"
		"           bits (default: ECC strength minus 3, so 5 for BCH8)\n"
		"With no partitions named, every NAND partition is scanned.\n"
		"Never writes to the flash.\n"
		"Exit: 0 clean, 1 a refresh is called for, 2 data already lost,\n"
		"      3 a partition could not be read (results incomplete).\n",
		argv0);
}

int main(int argc, char **argv)
{
	struct devstat tot;
	int opt, scan_error = 0, rc = 0;

	while ((opt = getopt(argc, argv, "vw:h")) != -1) {
		switch (opt) {
		case 'v':
			verbose = 1;
			break;
		case 'w':
			warn_at = atoi(optarg);
			break;
		default:
			usage(argv[0]);
			return 1;
		}
	}

	memset(&tot, 0, sizeof(tot));

	if (optind == argc) {
		scan_error = scan_all(&tot) < 0;
	} else {
		for (int i = optind; i < argc; i++) {
			const char *n = argv[i];

			if (!strncmp(n, "/dev/", 5))
				n += 5;
			if (scan_dev(n, &tot) < 0)
				scan_error = 1;
		}
	}

	printf("total: %llu blocks, %llu bad, %llu corrected bits, worst ECC step %u\n",
	       tot.blocks, tot.bad, tot.corrected, tot.worst.worst);
	if (scan_error) {
		printf("total: at least one partition could not be read; the figures\n"
		       "       above are incomplete\n");
		rc = 3;
	}
	if (tot.uncorrectable)
		printf("total: %llu UNCORRECTABLE errors\n", tot.uncorrectable);

	if (refresh_needed) {
		unsigned shown = sizeof(refresh_list) / sizeof(refresh_list[0]);

		if (refresh_needed < shown)
			shown = refresh_needed;
		printf("\n%u partition(s) need a refresh:\n", refresh_needed);
		for (unsigned i = 0; i < shown; i++)
			printf("  %s\n", refresh_list[i]);
		if (refresh_needed > shown)
			printf("  ... and %u more\n", refresh_needed - shown);
		printf("Nothing was written.  Get the owner's explicit approval before\n"
		       "flashing any of these.\n");
		rc = tot.uncorrectable ? 2 : 1;
	} else if (tot.blocks && !scan_error) {
		printf("no refresh needed: %u of %u ECC bits left on the worst block\n",
		       tot.ecc_strength - tot.worst.worst, tot.ecc_strength);
	}
	return rc;
}
