# Rivo VPN <!--TAG-->

প্রতিটি ফোনের ধরনের জন্য **আলাদা APK** দেওয়া আছে — কোনো zip নেই। নিজের ফোনের ধরন মিলিয়ে
একটি ফাইল ডাউনলোড করে সরাসরি ইনস্টল করুন।

Each CPU family has its **own APK** — there is no zip. Download the one match for your
phone and install it directly.

> **প্রথমে জেনে নিন আপনার ফোন কোনটি** · Not sure which one?
> **Settings → About phone** এ `CPU` / `Processor` দেখুন (অথবা `adb shell getprop ro.product.cpu.abi`)।
> Almost every phone sold since ~2017 is **arm64-v8a**.

## এই রিলিজে নতুন কী · What's new in <!--TAG-->

**Home আর সংযোগের স্ক্রিন এখন শান্ত।** Connected থাকলে সবুজ blob-ই একমাত্র সংকেত — কোনো
আলাদা status কার্ড নেই, ring-এর উপরেও লেখা নেই। কার্ড আসে শুধু তখনই, যখন সেটাই একমাত্র
জায়গা যেখানে কিছু জানার থাকে: সংযোগ হচ্ছে, আবার সংযোগ হচ্ছে, সংযোগ বিচ্ছিন্ন হচ্ছে,
ব্যর্থ হয়েছে, বা kill-switch আটকে দিয়েছে।

**Home quiets down.** While connected, the green blob is the only state signal — no
separate status card and nothing written over the ring. The card appears only where it
is the one place you learn something: connecting, reconnecting, disconnecting, failed,
or blocked by the kill switch.

**যে ফাইল পাঠিয়েছে, তার কথা এখন পৌঁছায়।** `.rivo` ফাইলে এখন sender-এর একটি বার্তা আর
একটি লিঙ্ক থাকতে পারে — লিঙ্কটি কখনো URL হিসেবে দেখানো হয় না, বরং sender-এর দেওয়া
শব্দে (যেমন "chanel") একটি বাটন হিসেবে আসে। বার্তাটি Import-এর সময় এবং Home-এ প্রতিবার
সংযোগ করার সময় দেখা যায়। Settings → Messages-এ একাধিক বার্তা সেভ করে রাখা যায় এবং
Export-এর সময় বেছে নেওয়া যায়।

**The sender's message arrives.** A `.rivo` file can now carry a short note and a link.
The URL is never printed: it arrives as a button labelled with the sender's own word.
The note shows at import time and on Home on every connection. Settings → Messages keeps
a library of notes to pick from at export time.

**লক করা ফাইল আরও বেশি চুপ।** যে ফাইল লক করা, সেটি Import ও Home-এ শুধু তার নাম দেখায় —
প্রোটোকল, হোস্ট, পোর্ট বা শংসাপত্র কিছুই নয়। আবার export করলেও Password, Recipients ও
Expiry বদলানো যায় না; sender-এর সময়সীমা read-only হিসেবে দেখানো হয় এবং কখনো ছোট করা যায় না।

**Locked files say less.** A locked file shows only the name its sender typed — never the
protocol, host, port or credentials. Re-exporting it cannot change the password,
recipients or expiry: the sender's expiry is shown read-only and can never be shortened.

**নতুন লোগো ও স্প্ল্যাশ।** অ্যাপ আইকন এখন adaptive (Android 8+) ও monochrome (Android 13+
themed icons), এবং পুরোনো ফোনেও চালু হওয়ার সময় লোগোটি দেখা যায়।

**New mark and splash.** The launcher icon is adaptive and monochrome, and older devices
now show the logo while the app starts.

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
