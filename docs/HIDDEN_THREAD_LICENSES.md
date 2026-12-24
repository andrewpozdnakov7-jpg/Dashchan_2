# HiddenThread

Slooop adapts the Java HiddenThread codec from [Sayachan 0.1.17](https://github.com/ezzzzzzzzh/saechka/tree/0.1.17) by ezzzzzzzzh under GPL-3.0-or-later. See [COPYING](../COPYING). The codec implements the format from [anon25519's original HiddenThread](https://github.com/anon25519/hiddenthread).

## Compatibility and privacy

- The image carries the message. Without a password or a recipient key, any compatible reader can open it. An image host that resizes or re-encodes the pixels can destroy the message, even if the image still looks the same.
- Password and recipient modes use the existing HiddenThread format for interoperability. Treat the format as a way to exchange hidden messages on a board. It provides limited protection for weak passwords, and the PNG remains available to the board and anyone who downloads it.
- Remembered credentials are encrypted locally with an Android Keystore key and excluded from backup. Decoded text is held in a bounded in-memory cache, with no logging, automatic publishing or extraction of embedded files. Passwords can be explicitly imported or exported in UTF-8 TXT, with one password per line. The exported file contains plaintext and private keys stay in the local credential store.
- Automatic checks are opt-in by board. Prefetch stores original PNGs under the normal media-cache retention policy and is limited to 4 MiB per image and 16 MiB per thread visit on unmetered networks. The decoder accepts up to 12 megapixels, subject to the app heap, up to 64 KiB of embedded data and up to 4 MiB of expanded archive data.

## Original HiddenThread license

MIT License

Copyright (c) 2021 anon25519

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
