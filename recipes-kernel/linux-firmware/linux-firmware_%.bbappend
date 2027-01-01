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

# Bluetooth sticks that can do LE Audio. The packages of these vendors hold the
# firmware of their Wi-Fi parts too, which is many times the size.
PACKAGES =+ "${PN}-libretouch-bluetooth-usb"
SUMMARY:${PN}-libretouch-bluetooth-usb = "Firmware of USB Bluetooth controllers from Realtek and MediaTek"
LICENSE:${PN}-libretouch-bluetooth-usb = "Firmware-rtlwifi_firmware & Firmware-mediatek"
FILES:${PN}-libretouch-bluetooth-usb = " \
    ${nonarch_base_libdir}/firmware/rtl_bt/rtl8761*u* \
    ${nonarch_base_libdir}/firmware/rtl_bt/rtl8851bu* \
    ${nonarch_base_libdir}/firmware/rtl_bt/rtl8852*u* \
    ${nonarch_base_libdir}/firmware/rtl_bt/rtl8922au* \
    ${nonarch_base_libdir}/firmware/mediatek/BT_RAM_CODE_MT7922_1_1_hdr.bin* \
    ${nonarch_base_libdir}/firmware/mediatek/BT_RAM_CODE_MT7961_1_2_hdr.bin* \
    ${nonarch_base_libdir}/firmware/mediatek/mt7925/BT_RAM_CODE_MT7925_1_1_hdr.bin* \
"
RDEPENDS:${PN}-libretouch-bluetooth-usb = "${PN}-rtl-license ${PN}-mediatek-license"
