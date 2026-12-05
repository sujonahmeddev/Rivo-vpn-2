# Rivo VPN <!--TAG-->

প্রতিটি ফোনের ধরনের জন্য **আলাদা APK** দেওয়া আছে — কোনো zip নেই। নিজের ফোনের ধরন মিলিয়ে
একটি ফাইল ডাউনলোড করে সরাসরি ইনস্টল করুন।

Each CPU family has its **own APK** — there is no zip. Download the one match for your
phone and install it directly.

> **প্রথমে জেনে নিন আপনার ফোন কোনটি** · Not sure which one?
> **Settings → About phone** এ `CPU` / `Processor` দেখুন (অথবা `adb shell getprop ro.product.cpu.abi`)।
> Almost every phone sold since ~2017 is **arm64-v8a**.

## এই রিলিজে নতুন কী · What's new in <!--TAG-->

**লক করা ফাইলের প্রোটোকল আর দেখা যাবে না — History-তেও না।** আগের ভার্সনে যে ফাইল কেউ লক করে
পাঠিয়েছে, তার History সারিতে আর Home-এর Recent Connections-এ প্রোটোকলের নাম (যেমন
`DNSTT + SSH`) দেখা যেত। ভুলটা পুরোনো: আগের বিল্ডগুলো History-তে প্রোটোকলের নাম লিখে রাখত,
আর লক করা ফাইলের বেলায়ও একইভাবে লিখত। এখন History সারি তার নিজের লেখা নামের উপর ভরসা করে না —
যে ফাইলটার কথা বলছে, সেটা এখন লকড কি না দেখে। অ্যাপ খোলার সময় পুরোনো সারিগুলোও একবার ঠিক
করে নেওয়া হয়, তাই আপডেট করার পরেই ঠিক হয়ে যাবে।

**A locked file's protocol is no longer shown — not even in History.** In the previous
version, the History row and Home's Recent Connections printed the protocol name (for
example `DNSTT + SSH`) for a file its sender had locked. The mistake was old: earlier builds
recorded the protocol name into the history row, including for locked files. A history row no
longer trusts the text stored beside it — it asks whether the file it names is locked right
now. Rows already on the phone are repaired once at startup, so updating is enough.

**আরও তিনটি জায়গা বন্ধ।** Collection-এর ভেতরের ছোট টাইল প্রোটোকলের দুই অক্ষর দেখাত, ফাইল সেভ
করার পরের বার্তা ও এডিটরের লগ প্রোটোকলের নাম নিত, আর সার্ভিস নিজের সিদ্ধান্তে লক ফ্ল্যাগটা
আবার যাচাই করে না। তিনটিই এখন লক-সচেতন।

**Three more closed.** The small tile inside a Collection showed the protocol's two letters,
the save confirmation and the editor's log line named the protocol, and the service did not
re-check the lock flag on its own paths. All three now respect the lock.

**প্রোটোকল লুকানোই থাকে — অন্যান্য জিনিস অপরিবর্তিত।** সংযোগ, গতি, ব্যাটারি, ট্রানজিশন আর
স্পর্শের শব্দ আগের মতোই আছে। কোনো ফিচার বাদ যায়নি, শুধু লক করা ফাইলের নাম আর কোথাও দেখা
যায় না।

**Nothing else moved.** Connecting, speed, battery, the screen transitions and the tap sounds
are exactly as they were. Nothing was removed; a locked file's protocol is simply never
named anywhere.

## কোন ফাইল কোন ডিভাইসে চলবে · Which file works on which device

| ফাইল · File | আকার · Size | SHA-256 |
|---|---|---|
<!--ASSETS-->

### `rivo-vpn-<!--TAG-->-arm64-v8a-most-phones.apk`

**এটাই বেশিরভাগ মানুষের জন্য।** · **This is the one for almost everyone.**

- 64-bit ARM (`arm64-v8a`) ফোন — 2017-এর পরের প্রায় সব Android ফোন।
- Samsung Galaxy (S8 ও পরের), Google Pixel (সব), OnePlus, Xiaomi/Redmi, Realme, Oppo, Vivo,
  Motorola, Nokia, Sony, Nothing, Asus, Infinix, Tecno, iTel — সব আধুনিক মডেল।
- Android 5.0 (API 21) থেকে সর্বশেষ Android পর্যন্ত।
- সবচেয়ে ছোট ফাইল, তাই সবচেয়ে দ্রুত ইনস্টল।

Covers every **64-bit ARM** phone — effectively all Android phones released since ~2017,
including Samsung Galaxy S8 and later, every Pixel, and current Xiaomi/Redmi, Realme, Oppo,
Vivo, Motorola, Nokia, Sony and Nothing models, on Android 5.0 (API 21) through the latest
release. Smallest download of the four.

### `rivo-vpn-<!--TAG-->-armeabi-v7a-older-32bit-phones.apk`

- পুরোনো **32-bit ARM** ফোন (2017-এর আগের মডেল, খুব সস্তা এন্ট্রি-লেভেল ফোন)।
- 64-bit ফোনেও ইনস্টল হবে, কিন্তু arm64 ফাইলটাই বেছে নিন — ছোট ও দ্রুত।

For **older 32-bit ARM** phones — pre-2017 models and low-end entry-level handsets. It also
installs on 64-bit hardware, but prefer the arm64 file there: it is smaller and faster.

### `rivo-vpn-<!--TAG-->-x86_64-emulators-and-x86-tablets.apk`

- **এমুলেটর** (Android Studio / BlueStacks 64-bit) এবং বিরল **Intel/AMD x86_64 ট্যাবলেট**।

For **emulators** (Android Studio, 64-bit BlueStacks) and the rare **Intel/AMD x86_64
tablet**. Not for normal phones.

### `rivo-vpn-<!--TAG-->-x86-old-32bit-emulators.apk`

- শুধু পুরোনো **32-bit x86 এমুলেটর**।

Only for **old 32-bit x86 emulators**. No modern phone uses this.

### `rivo-vpn-<!--TAG-->-universal-any-device-bigger-download.apk`

- **যেকোনো ফোনে** ইনস্টল হবে — arm64 আর armv7 দুটোই ভেতরে আছে।
- নিজের ফোনের ABI জানা থাকলে এটি দরকার নেই; ছোট ফাইলটি নিন — দ্রুত নামে, ইনস্টলও দ্রুত।
- এমুলেটর/Intel ট্যাবলেটের জন্য এটি নয় — ওদের উপরের `x86` / `x86_64` ফাইল দিন।

**Installs on any phone** — it contains both ARM ABIs (64-bit phones also run the 32-bit
libraries). Prefer the smaller file for your CPU if you know it. This one does **not** cover
x86 emulators or Intel/AMD tablets; use the per-ABI files above for those.

## ইনস্টল না হলে · If the install fails

| যা দেখাচ্ছে · What you see | করণীয় · What to do |
|---|---|
| "There was a problem parsing the package" | ফাইলটা অসম্পূর্ণ নেমেছে — আবার নামান, এবং `.sha256sum` দিয়ে মিলিয়ে নিন। মোবাইল ডেটায় বড় ফাইল প্রায়ই অসম্পূর্ণ নামে। |
| "App not installed" | পুরোনো Rivo ভিন্ন কী দিয়ে সাইন করা ছিল, অথবা স্টোরেজ কম। পুরোনোটা আনইনস্টল করে নতুনটা দিন (কনফিগ হারাবেন)। |
| "App not installed as package appears to be invalid" | ফাইলটির নাম বদলে গেছে (যেমন `...apk.1`)। নাম ঠিক করে `.apk` করুন। |
| ইনস্টল অপশনই আসে না | ডিভাইস Android 5.0-এর নিচে। |

**The universal APK is now ARM-only** (about half its old size) because a 131 MiB file was what
failed to install on older phones. Every phone is covered by it; x86 emulators use their own files.

## ইনস্টল করার নিয়ম · How to install

1. উপরের টেবিল থেকে নিজের ডিভাইসের ফাইলটি নামান · Download the file matching your device.
2. `Settings → Apps → Special access → Install unknown apps` এ ব্রাউজার/ফাইল ম্যানেজারকে অনুমতি দিন
   · Allow the browser/file manager to install unknown apps.
3. APK-টি খুলে Install চাপুন · Open the APK and tap Install.
4. ইতিমধ্যে Rivo VPN থাকলে **আনইনস্টল করবেন না** — একই কী দিয়ে সাইন করা, তাই সরাসরি আপডেট হবে
   · If Rivo VPN is already installed, do **not** uninstall it: same signing key, so it
   updates in place and keeps your configs, history and logs.

## যাচাই করুন · Verify your download

প্রতিটি APK-এর পাশে `.sha256sum` ফাইল আছে · Each APK ships a `.sha256sum` file:

```bash
sha256sum -c rivo-vpn-<!--TAG-->-arm64-v8a-most-phones.apk.sha256sum
```

Windows PowerShell:

```powershell
Get-FileHash .\rivo-vpn-<!--TAG-->-arm64-v8a-most-phones.apk -Algorithm SHA256
```

## সাইনিং পরিচয় · Signing identity

নিচের শংসাপত্র দিয়েই সব APK সাইন করা · All APKs are signed by this certificate:

```
SHA-256: <!--FINGERPRINT-->
```

এই আঙুলের ছাপ বদলে গেলে বুঝবেন ফাইলটি ভুয়া — আপডেটও ইনস্টল হবে না।
If this fingerprint ever differs, the file is not ours — and an update would not install anyway.

## একটি গুরুত্বপূর্ণ সীমাবদ্ধতা · One honest limitation

এই রিলিজটি **ইনস্টল হয় ও সঠিকভাবে সাইন করা**, কিন্তু কোনো প্রোটোকল আসল সার্ভারের সাথে কাজ করে
কি না তা এখনো ডিভাইসে যাচাই করা হয়নি।

This release **installs and is correctly signed**, but no protocol has yet been verified
against a real server on a physical device. Please test with your own server and report back.
