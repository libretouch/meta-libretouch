# SPDX-License-Identifier: GPL-2.0-only
# The upstream linux-firmware Makefile's copy-firmware.sh does NOT install
# TIInit Bluetooth init scripts or wl127x-nvs.bin. These are needed by
# the wl18xx/wl12xx drivers and are shipped in the source but must be
# explicitly installed here to populate the linux-firmware-wlcommon package.
do_install:append() {
    # Install Bluetooth TIInit scripts (wlcommon package)
    for f in TIInit_6.2.31.bts TIInit_6.6.15.bts TIInit_7.2.31.bts; do
        if [ -f "${S}/ti-connectivity/$f" ]; then
            install -m 0644 -D "${S}/ti-connectivity/$f" \
                "${D}${nonarch_base_libdir}/firmware/ti-connectivity/$f"
        fi
    done

    # Install wl127x-nvs.bin (wlcommon package)
    if [ -f "${S}/ti-connectivity/wl127x-nvs.bin" ]; then
        install -m 0644 -D "${S}/ti-connectivity/wl127x-nvs.bin" \
            "${D}${nonarch_base_libdir}/firmware/ti-connectivity/wl127x-nvs.bin"
    fi

    # Create wl1271-nvs.bin symlink -> wl127x-nvs.bin (wlcommon package)
    if [ -f "${D}${nonarch_base_libdir}/firmware/ti-connectivity/wl127x-nvs.bin" ]; then
        ln -sf wl127x-nvs.bin \
            "${D}${nonarch_base_libdir}/firmware/ti-connectivity/wl1271-nvs.bin"
    fi

    # TIInit_11.8.32.bts - requested by BT driver but not in every upstream
    # linux-firmware release (20240909 had none); install if present
    if [ -f "${S}/ti-connectivity/TIInit_11.8.32.bts" ]; then
        install -m 0644 -D "${S}/ti-connectivity/TIInit_11.8.32.bts" \
            "${D}${nonarch_base_libdir}/firmware/ti-connectivity/TIInit_11.8.32.bts"
    fi

    # wl18xx-conf.bin - board-specific config requested by WiFi driver;
    # not in upstream linux-firmware; install if present
    if [ -f "${S}/ti-connectivity/wl18xx-conf.bin" ]; then
        install -m 0644 -D "${S}/ti-connectivity/wl18xx-conf.bin" \
            "${D}${nonarch_base_libdir}/firmware/ti-connectivity/wl18xx-conf.bin"
    fi
}
