# SPDX-License-Identifier: GPL-2.0-only
#
# meta-multimedia builds wireplumber.service but enables nothing, because
# upstream expects a desktop session to start the *user* unit.  This is an
# appliance with no session: PipeWire runs as a system service, so its session
# manager has to come up with it.  PipeWire without a session manager starts
# and then does nothing -- no device is probed, no node is created, and
# Batahola finds nothing to link its sink to.
SYSTEMD_SERVICE:${PN} = "wireplumber.service"
SYSTEMD_AUTO_ENABLE = "enable"
