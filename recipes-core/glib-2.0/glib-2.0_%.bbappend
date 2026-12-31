# SPDX-License-Identifier: GPL-2.0-only
#
# The library that reads the descriptions for scripting languages, in a package
# of its own: nothing on the device links to it.
PACKAGES =+ "libgirepository"
FILES:libgirepository = "${libdir}/libgirepository-2.0${SOLIBS}"
