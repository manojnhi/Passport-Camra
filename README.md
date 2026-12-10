# Passport-Camra

## Online / Offline mode (v2.2)

Settings has an **Online | Offline** switch and **two separate link buttons**:

* **Paste ONLINE link** - for the internet relay. On the shop PC open the QR window, choose *Online*, tap *Copy link*, send the link to the phone, copy it there and tap this button.
* **Paste OFFLINE link** - for the same WiFi (no internet). On the shop PC open the QR window, choose *Offline*, tap *Copy link*, send the link to the phone, copy it there and tap this button.

Each link is saved on its own, so you can keep both and just switch the mode. Pasting an offline link into the online button (or the other way round) shows a clear message instead of failing.

* **Online**: the photo is locked (encrypted) and sent through the internet relay. Works on any network.
* **Offline**: the photo is locked with the shop PC's public key (NaCl box, same as the phone web page) and goes straight to the shop PC over the WiFi.
  Use *Test offline connection* to check that the PC answers.

### What changed in 2.2

* Fixes **"Could not send (code 400)"** in Offline mode. The shop PC (bg_server.py) only accepts locked photos; the old app sent plain photos, so the PC refused them with 400.
  The offline link must contain the PC key (`...#m=lan&k=...&p=...`). Old links without `p=` are refused with a clear message - copy the link again from the QR window.
* Separate Online / Offline link buttons and separate Unlink buttons.
* Error messages now show the reason sent by the shop PC, e.g. `code 403: invalid or old QR code`.
* Settings screen scrolls on small phones.

New file: `NaclBox.java` (crypto_box: X25519 + XSalsa20 + Poly1305, no extra library). It was tested against TweetNaCl: packets from 0 bytes up to 3 MB are opened correctly by `nacl.box.open`.
