FILESEXTRAPATHS:prepend := "${THISDIR}/systemd:"

# PID 1 otherwise retries a NETLINK_NETFILTER socket for every unit start;
# without nfnetlink in the kernel each attempt is a failing modprobe that
# blocks PID 1, about 10 s of boot on this hardware.  See the patch.
SRC_URI += "file://0001-core-only-open-nfnetlink-when-a-unit-has-NFTSet-entr.patch"
