// SPDX-License-Identifier: GPL-2.0-only
/*
 * libretouch-gif-player: plays an animated GIF on the SSD1327 OLED display
 * using LVGL's DRM/KMS driver.
 *
 * The GIF file is read fully into memory and handed to LVGL as a
 * `lv_image_dsc_t` "variable" source, which routes to LVGL's built-in
 * gifdec decoder without needing LVGL's virtual filesystem driver.
 */
#define _POSIX_C_SOURCE 200809L

#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "lvgl.h"

static uint8_t *read_file(const char *path, size_t *out_size)
{
	FILE *f;
	long size;
	uint8_t *buf;

	f = fopen(path, "rb");
	if (!f) {
		perror(path);
		return NULL;
	}

	if (fseek(f, 0, SEEK_END) != 0) {
		fclose(f);
		return NULL;
	}

	size = ftell(f);
	if (size <= 0) {
		fclose(f);
		return NULL;
	}
	rewind(f);

	buf = malloc((size_t)size);
	if (!buf) {
		fclose(f);
		return NULL;
	}

	if (fread(buf, 1, (size_t)size, f) != (size_t)size) {
		free(buf);
		fclose(f);
		return NULL;
	}

	fclose(f);
	*out_size = (size_t)size;
	return buf;
}

/* Registered with lv_tick_set_cb() below; LVGL calls this as its tick source. */
static uint32_t custom_tick_get(void)
{
	struct timespec ts;

	clock_gettime(CLOCK_MONOTONIC, &ts);
	return (uint32_t)(ts.tv_sec * 1000 + ts.tv_nsec / 1000000);
}

/* Only registered with lv_log_register_print_cb() when -vv is passed. */
static void log_print_cb(lv_log_level_t level, const char *buf)
{
	(void)level;
	fputs(buf, stderr);
}

static void usage(const char *prog)
{
	fprintf(stderr, "Usage: %s [-vv] <path-to.gif> [/dev/dri/cardX]\n", prog);
}

int main(int argc, char **argv)
{
	int arg_i = 1;
	bool verbose = false;
	const char *gif_path;
	const char *drm_device = "/dev/dri/card0";
	size_t gif_size = 0;
	uint8_t *gif_data;
	lv_display_t *disp;
	lv_obj_t *gif;
	lv_image_dsc_t img_dsc;

	if (argc > arg_i && strcmp(argv[arg_i], "-vv") == 0) {
		verbose = true;
		arg_i++;
	}

	if (argc - arg_i < 1 || argc - arg_i > 2) {
		usage(argv[0]);
		return 2;
	}

	gif_path = argv[arg_i];
	if (argc - arg_i == 2)
		drm_device = argv[arg_i + 1];

	gif_data = read_file(gif_path, &gif_size);
	if (!gif_data) {
		fprintf(stderr, "Failed to read GIF file: %s\n", gif_path);
		return 1;
	}

	lv_init();

	if (verbose)
		lv_log_register_print_cb(log_print_cb);

	/*
	 * lv_tick_get() no longer reads the LV_TICK_CUSTOM_SYS_TIME_EXPR macro
	 * from lv_conf.h in this LVGL version - it's dead config left over from
	 * an older API. The tick source must be registered at runtime via
	 * lv_tick_set_cb(); the fbdev/sdl drivers do this internally but the
	 * DRM driver doesn't, so without this call lv_tick_get() always returns
	 * 0, and GIF frame timing (which depends on elapsed ticks) never
	 * advances past the first frame.
	 */
	lv_tick_set_cb(custom_tick_get);

	disp = lv_linux_drm_create();
	if (!disp) {
		fprintf(stderr, "lv_linux_drm_create() failed\n");
		return 1;
	}
	lv_linux_drm_set_file(disp, drm_device, -1);

	/*
	 * lv_linux_drm_set_file() is void and only calls lv_display_set_resolution()
	 * on its success path, so on failure the display is left at the 800x480
	 * placeholder lv_linux_drm_create() starts with. That's the only externally
	 * visible signal we have that DRM/KMS setup failed silently.
	 */
	if (lv_display_get_horizontal_resolution(disp) == 800 &&
	    lv_display_get_vertical_resolution(disp) == 480) {
		fprintf(stderr,
			"Failed to initialize DRM display %s (no connected connector, "
			"permission denied, or atomic modeset failed).\n", drm_device);
		return 1;
	}

	lv_obj_set_style_bg_color(lv_screen_active(), lv_color_black(), 0);

	gif = lv_gif_create(lv_screen_active());

	memset(&img_dsc, 0, sizeof(img_dsc));
	img_dsc.header.magic = LV_IMAGE_HEADER_MAGIC;
	img_dsc.data_size = (uint32_t)gif_size;
	img_dsc.data = gif_data;

	lv_gif_set_src(gif, &img_dsc);

	/* lv_gif_set_src() bails out before calling lv_image_set_src() if the
	 * GIF header failed to parse, leaving the widget's image source NULL. */
	if (lv_image_get_src(gif) == NULL) {
		fprintf(stderr, "Failed to decode GIF file (not a valid GIF?): %s\n", gif_path);
		return 1;
	}

	lv_obj_center(gif);

	printf("Playing %s on %s. Press Ctrl+C to exit.\n", gif_path, drm_device);
	fflush(stdout);

	for (;;) {
		uint32_t sleep_ms = lv_timer_handler();
		struct timespec req;

		if (sleep_ms == LV_NO_TIMER_READY || sleep_ms > 50)
			sleep_ms = 50;

		req.tv_sec = sleep_ms / 1000;
		req.tv_nsec = (long)(sleep_ms % 1000) * 1000000L;
		nanosleep(&req, NULL);
	}

	return 0;
}
