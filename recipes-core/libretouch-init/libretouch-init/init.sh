#!/bin/sh
# SPDX-License-Identifier: GPL-2.0-only
#
# Common initramfs init script for SoundTouch USB boot (libretouch-usb) and
# USB-RNDIS netboot (libretouch-net).
#
# Tries USB storage (/dev/sda2) first, then NFS root, and switch_roots to
# whichever succeeds.  libretouch-usb always has the former; libretouch-net has
# neither unless nfsroot= was set, so it falls back to a BusyBox shell for
# rescue/debug -- netboot's whole purpose.
#
# The USB rootfs itself can also redirect the boot to an NFS root, by
# carrying /etc/cmdline with an nfsroot= entry -- lets a development NFS
# target be picked without touching U-Boot's env or reflashing the stick.
# Otherwise NFS root falls back to nfsroot= on the kernel command line, same
# as the redirect's syntax: nfsroot=[<server-ip>:]<root-dir>[,<nfs-options>]

export PATH=/sbin:/bin:/usr/sbin:/usr/bin

# Extract the nfsroot= value from a cmdline-style file (space/newline
# separated key=value tokens); prints nothing if absent.
parse_nfsroot() {
    local result=""
    for arg in $(cat "$1" 2>/dev/null); do
        case "$arg" in
            nfsroot=*) result=${arg#nfsroot=} ;;
        esac
    done
    printf '%s' "$result"
}

# The board's own MAC address, out of the AM335x eFuse and read exactly the way
# the BootROM and U-Boot read it: CONTROL_MODULE MAC_ID0, bytes 0-3 from the
# high word at 0x44E10634 and bytes 4-5 from the low word at 0x44E10630.
# Prints nothing when the eFuse cannot be read or is blank.
#
# Sliced as text rather than computed.  devmem always prints eight hex digits,
# so the bytes can just be picked out, and shifting a word whose top bit is set
# is not something every /bin/sh gets right.
efuse_mac() {
    local hi lo rest b0 b1 b2 b3 b4 b5

    hi=$(devmem 0x44E10634 2>/dev/null) || return
    lo=$(devmem 0x44E10630 2>/dev/null) || return
    hi=${hi#0x}
    lo=${lo#0x}
    [ ${#hi} -eq 8 ] && [ ${#lo} -eq 8 ] || return

    # An unprogrammed eFuse reads all-ones or all-zeroes; neither is an address.
    case "$hi" in
        FFFFFFFF|ffffffff|00000000) return ;;
    esac

    b0=${hi#??????}
    rest=${hi#????}; b1=${rest%??}
    rest=${hi#??};   b2=${rest%????}
    b3=${hi%??????}
    b4=${lo#??????}
    rest=${lo#????}; b5=${rest%??}

    printf '%s:%s:%s:%s:%s:%s' "$b0" "$b1" "$b2" "$b3" "$b4" "$b5"
}

# Hand this initramfs' /lib/modules over to the root filesystem we are about
# to switch to, so the running system keeps using the modules that shipped
# with the kernel it booted instead of the ones on the rootfs.  Only done when
# the image dropped /etc/modules-handover (see libretouch-initramfs.bb); the
# initramfs then carries the complete module set rather than just the few
# needed to reach the root device.
#
# switch_root deletes the initramfs, so the modules cannot simply be
# bind-mounted across: they are first moved onto a tmpfs, which is a separate
# filesystem and therefore one that switch_root's recursive delete will not
# descend into, and that tmpfs is then moved onto /lib/modules of the new
# root.  Moving (rather than copying) keeps the peak memory at roughly one
# copy of the modules on a 128 MB machine.
handover_modules() {
    mkdir -p /modules
    if ! mount -t tmpfs -o mode=0755 modules /modules; then
        echo "WARNING: no tmpfs for the module handover; rootfs modules will be used"
        return 1
    fi
    # On failure, drop the tmpfs again: it would otherwise be left behind
    # unreachable once the new root is moved into place, and the rootfs' own
    # /lib/modules is the fallback anyway.
    if ! mv /lib/modules/* /modules/; then
        echo "WARNING: failed to move kernel modules onto the tmpfs"
        umount /modules
        return 1
    fi
    # mkdir -p, because the rootfs is not required to have /lib/modules at all.
    mkdir -p /rootfs/lib/modules
    if ! mount -o move /modules /rootfs/lib/modules; then
        echo "WARNING: failed to move the module tmpfs to /rootfs/lib/modules"
        umount /modules
        return 1
    fi
    echo "Kernel modules handed over to the rootfs."
}

# The kernel resets the board when nothing has opened the watchdog after a
# minute.  That is right for a start that got stuck, but not for somebody
# working in the rescue shell.
rescue_shell() {
    ( while :; do echo; sleep 10; done > /dev/watchdog ) &
    exec /bin/sh
}

# Mount essential filesystems
mount -t proc proc /proc
mount -t sysfs sysfs /sys
mount -t devtmpfs devtmpfs /dev
mount -t debugfs debugfs /sys/kernel/debug

# Load the USB mass-storage root stack from this initramfs.  The root
# filesystem itself is on USB, so these cannot be deferred to the rootfs.
# ext4/jbd2/mbcache are here for the same reason: the root filesystem's own
# type is ext4, so its driver has to be loaded before it can be mounted.
for module in phy_am335x_control phy_am335x musb_hdrc musb_dsps usb_storage sd_mod jbd2 mbcache ext4; do
    modprobe "$module" || echo "WARNING: failed to load $module"
done

# Print a banner so we know initramfs is running
echo "=== SoundTouch Initramfs ==="

ROOT_SOURCE=""

# --- USB-A host mode mux -----------------------------------------------
# Historically needed to force USB-A host mode: configures the microbsel
# GPIO (GPIO0_4) and resets the MUSB controller so the USB-A host port
# re-enumerates after the mux switch.  Re-enable if USB storage stops being
# found below (git history: this was added incrementally to fix real
# enumeration failures, so don't drop it for good without re-testing on
# hardware).
#
# echo "Configuring microbsel GPIO (GPIO0_4) for USB-A host mode..."
# if [ ! -d /sys/class/gpio/gpio614 ]; then
#     echo 614 > /sys/class/gpio/export 2>/dev/null || echo "  (already exported)"
# fi
# echo out > /sys/class/gpio/gpio614/direction 2>/dev/null || true
# echo 0 > /sys/class/gpio/gpio614/value 2>/dev/null || true
#
# echo "Resetting MUSB controller (unbind/rebind musb-dsps)..."
# MUSB_DEV="47401400.usb"
# MUSB_DRV="/sys/bus/platform/drivers/musb-dsps"
# if [ -d "$MUSB_DRV" ]; then
#     echo "$MUSB_DEV" > "$MUSB_DRV/unbind" 2>/dev/null || true
#     sleep 1
#     echo "$MUSB_DEV" > "$MUSB_DRV/bind" 2>/dev/null || true
#     sleep 1
# fi
# -------------------------------------------------------------------------

NFSROOT_CMDLINE=$(parse_nfsroot /proc/cmdline)
if [ -n "$NFSROOT_CMDLINE" ]; then
    # The USB-RNDIS boot has an explicit NFS root.  USB-A storage cannot be
    # present while the shared controller is in the Micro-USB gadget role.
    echo "Kernel command line requests NFS root; skipping USB storage wait."
    RETRIES=0
else
    echo "Waiting for USB root device /dev/sda2..."
    RETRIES=15
fi

# Wait up to 15 seconds for /dev/sda2 to appear when no NFS root was given.
COUNT=0
while [ $COUNT -lt $RETRIES ]; do
    COUNT=$((COUNT + 1))
    if [ -e /dev/sda2 ]; then
        echo "Found /dev/sda2 after ${COUNT} tries"
        break
    fi
    sleep 1

done

mkdir -p /rootfs

USB_FOUND=""
if [ -e /dev/sda2 ]; then
    echo "Mounting /dev/sda2 to /rootfs..."
    if mount -t ext4 -o rw,noatime /dev/sda2 /rootfs; then
        USB_FOUND="1"
        ROOT_SOURCE="/dev/sda2"
    else
        echo "WARNING: failed to mount /dev/sda2"
    fi
else
    echo "No USB root device found."
fi

# --- USB rootfs NFS redirect -----------------------------------------------
# Peek at the just-mounted USB rootfs for an nfsroot= redirect before
# committing to it -- see the file header.
NFSROOT="$NFSROOT_CMDLINE"
if [ -n "$USB_FOUND" ] && [ -f /rootfs/etc/cmdline ]; then
    NFSROOT=$(parse_nfsroot /rootfs/etc/cmdline)
    if [ -n "$NFSROOT" ]; then
        echo "USB rootfs /etc/cmdline requests nfsroot=${NFSROOT}; redirecting to NFS root."
        umount /rootfs
        ROOT_SOURCE=""
    fi
fi

# --- NFS root -------------------------------------------------------------
# Attempted if USB storage didn't give us a root, or the USB rootfs asked to
# be redirected above.  Falls back to nfsroot= on the kernel command line if
# neither of those provided one.
if [ -z "$ROOT_SOURCE" ]; then
    if [ -z "$NFSROOT" ]; then
        NFSROOT="$NFSROOT_CMDLINE"
    fi
    if [ -n "$NFSROOT" ]; then
        echo "Attempting NFS root mount (nfsroot=${NFSROOT})..."
        # Recreate the RNDIS gadget after U-Boot hands USB0 to Linux.  The
        # target-side network device from g_ether is usb0.
        #
        # Hand it the board's eFuse MAC, which is what the BootROM, SPL and
        # U-Boot all announced on the way here, so the DHCP server sees one
        # client for the whole boot rather than a new one at every stage.
        # Without dev_addr, u_ether invents a locally administered address and
        # the server leases the board yet another IP.  Not fatal if the eFuse
        # is unreadable -- the random address still works, it is just a
        # different lease.
        GADGET_MAC=$(efuse_mac)
        if [ -n "$GADGET_MAC" ]; then
            modprobe g_ether dev_addr="$GADGET_MAC" ||
                echo "WARNING: failed to load g_ether"
        else
            echo "WARNING: no eFuse MAC; g_ether will pick its own address"
            modprobe g_ether || echo "WARNING: failed to load g_ether"
        fi
        modprobe nfs || echo "WARNING: failed to load nfs"
        RETRIES=5
        COUNT=0
        while [ $COUNT -lt $RETRIES ] && [ ! -d /sys/class/net/usb0 ]; do
            COUNT=$((COUNT + 1))
            sleep 1
        done
        ip link set usb0 up || echo "WARNING: failed to bring up usb0"
        udhcpc -i usb0 -n -q -t 5 || echo "WARNING: udhcpc failed on usb0"

        NFS_SERVER_PATH=${NFSROOT%%,*}
        case "$NFSROOT" in
            *,*) NFS_OPTS=${NFSROOT#*,} ;;
            *)   NFS_OPTS="nolock" ;;
        esac

        if mount -t nfs -o "${NFS_OPTS},rw" "$NFS_SERVER_PATH" /rootfs; then
            ROOT_SOURCE="$NFS_SERVER_PATH (nfs)"
        else
            echo "WARNING: failed to mount NFS root $NFS_SERVER_PATH"
        fi
    else
        echo "No nfsroot= found (USB /etc/cmdline or kernel command line); skipping NFS root."
    fi
fi

# --- Fall back to the USB rootfs if a redirect was requested but its NFS
#     mount failed -- the USB stick is still right there and known-good.
if [ -z "$ROOT_SOURCE" ] && [ -n "$USB_FOUND" ]; then
    echo "NFS redirect failed; falling back to /dev/sda2..."
    if mount -t ext4 -o rw,noatime /dev/sda2 /rootfs; then
        ROOT_SOURCE="/dev/sda2"
    else
        echo "WARNING: failed to re-mount /dev/sda2"
    fi
fi

# --- Rescue shell if nothing worked ---------------------------------------
if [ -z "$ROOT_SOURCE" ]; then
    echo "No root filesystem found; dropping to shell."
    echo "Available block devices:"
    ls -la /dev/sd* 2>/dev/null || echo "  (none)"
    ls -la /dev/mmcblk* 2>/dev/null || echo "  (none)"
    rescue_shell
fi

# Verify rootfs has an init
if [ ! -x /rootfs/sbin/init ] && [ ! -x /rootfs/init ]; then
    echo "ERROR: No init found on mounted rootfs ($ROOT_SOURCE)!"
    ls -la /rootfs/sbin/init /rootfs/init 2>/dev/null || true
    rescue_shell
fi

if [ -f /etc/modules-handover ]; then
    handover_modules
fi

echo "Switching root to $ROOT_SOURCE..."
umount /proc
umount /sys

# Cleanly switch root
exec switch_root /rootfs /sbin/init
