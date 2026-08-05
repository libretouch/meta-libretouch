# meta-libretouch

An independent, community-developed Yocto/OpenEmbedded layer that builds a
minimal mainline-Linux system for the Bose® SoundTouch® 20 (Series III,
"spotty_sm2") hardware, based on the Texas Instruments AM335x SoC.

The goal is interoperability, repairability and the continued usability of
hardware after the manufacturer's software support ends. All source code,
recipes, device trees and patches in this layer are original work created by
the project's contributors.

---

## Disclaimer (English)

- **No affiliation.** This is an independent project. It is **not** developed,
  endorsed, sponsored, authorised or supported by Bose Corporation or any of
  its subsidiaries. Any relationship you might infer does not exist.
- **Trademarks.** "Bose" and "SoundTouch" are trademarks of Bose Corporation.
  They are used here **only descriptively** (nominative use) to identify the
  hardware this software is compatible with. No claim to these marks is made,
  and no Bose logo or branding is used.
- **No manufacturer software included.** This layer contains **no** original
  Bose firmware, binaries, or copyrighted material. It provides independently
  written software that runs on the device for the purpose of interoperability
  with the underlying hardware.
- **Purpose.** The layer is intended for lawful interoperability, repair,
  education and research on hardware you own. Studying, observing and testing a
  device you have lawfully acquired is a permitted act (cf. § 69d UrhG /
  Directive 2009/24/EC, and § 3 GeschGehG / Directive (EU) 2016/943).
- **No warranty.** The software is provided "AS IS", **without any warranty**
  of any kind. Installing custom software on embedded hardware can render the
  device permanently inoperable ("bricking"). **You do so entirely at your own
  risk.** The contributors accept no liability for any damage, data loss or
  loss of functionality.
- **Your responsibility.** Laws differ by jurisdiction. You are responsible for
  ensuring that your use of this software — and of any device you apply it to —
  is lawful where you live. If in doubt, seek qualified legal advice.

---

## Haftungsausschluss (Deutsch)

- **Keine Verbindung.** Dies ist ein unabhängiges Projekt. Es wird **nicht** von
  der Bose Corporation oder einem ihrer Tochterunternehmen entwickelt,
  gebilligt, gesponsert, autorisiert oder unterstützt. Eine geschäftliche oder
  sonstige Verbindung besteht nicht.
- **Marken.** „Bose" und „SoundTouch" sind Marken der Bose Corporation. Sie
  werden hier **ausschließlich beschreibend** (nominativ, § 23 MarkenG)
  verwendet, um die Hardware zu bezeichnen, mit der diese Software kompatibel
  ist. Es werden keinerlei Rechte an diesen Marken beansprucht; es werden keine
  Bose-Logos oder -Kennzeichen verwendet.
- **Keine Hersteller-Software enthalten.** Dieser Layer enthält **keine**
  Original-Firmware, keine Binärdateien und kein urheberrechtlich geschütztes
  Material von Bose. Er stellt eigenständig entwickelte Software bereit, die zum
  Zweck der Interoperabilität mit der Hardware auf dem Gerät läuft.
- **Zweck.** Der Layer dient der rechtmäßigen Interoperabilität, Reparatur,
  Bildung und Forschung an Hardware, die dir gehört. Das Studieren, Beobachten
  und Testen eines rechtmäßig erworbenen Geräts ist eine erlaubte Handlung
  (vgl. § 69d UrhG / Richtlinie 2009/24/EG sowie § 3 GeschGehG /
  Richtlinie (EU) 2016/943).
- **Keine Gewährleistung.** Die Software wird „WIE BESEHEN" und **ohne jegliche
  Gewährleistung** bereitgestellt. Das Aufspielen eigener Software auf
  Embedded-Hardware kann das Gerät dauerhaft unbrauchbar machen („Bricking").
  **Die Nutzung erfolgt vollständig auf eigene Gefahr.** Die Mitwirkenden
  übernehmen keine Haftung für Schäden, Datenverlust oder Funktionsverlust.
- **Deine Verantwortung.** Die Rechtslage unterscheidet sich je nach Land. Du
  bist selbst dafür verantwortlich, dass deine Nutzung dieser Software – und
  jedes Geräts, auf das du sie anwendest – an deinem Wohnort rechtmäßig ist. Im
  Zweifel hole qualifizierten rechtlichen Rat ein.

---

## License

Unless a file states otherwise in its own header (e.g. an `SPDX-License-Identifier`),
the contents of this layer are licensed under the terms noted per file. Yocto
metadata and kernel/U-Boot patches follow the license of the components they
apply to.
