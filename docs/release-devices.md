# Rivo VPN <!--TAG-->

প্রতিটি ফোনের ধরনের জন্য **আলাদা APK** দেওয়া আছে — কোনো zip নেই। নিজের ফোনের ধরন মিলিয়ে
একটি ফাইল ডাউনলোড করে সরাসরি ইনস্টল করুন।

Each CPU family has its **own APK** — there is no zip. Download the one match for your
phone and install it directly.

> **প্রথমে জেনে নিন আপনার ফোন কোনটি** · Not sure which one?
> **Settings → About phone** এ `CPU` / `Processor` দেখুন (অথবা `adb shell getprop ro.product.cpu.abi`)।
> Almost every phone sold since ~2017 is **arm64-v8a**.

## এই রিলিজে নতুন কী · What's new in <!--TAG-->

**কেউ পাঠানো ফাইল আর কখনো পাঠানো যাবে না।** যে ফাইলটি অন্য কেউ পাঠিয়ে লক করে দিয়েছে,
তা এখন শুধু ব্যবহার করা যাবে — আর কোনোভাবে পাঠানো, শেয়ার করা বা QR-এ দেখানো যাবে না।
Export তালিকায় সেই ফাইল আর দেখাই যাবে না, তার লগও লেখা হয় না, আর কোথাও তার প্রোটোকলের নামও
দেখা যাবে না।

**A file someone locked can never be passed on.** A configuration whose sender locked it is
now use-only: it cannot be exported, shared, or shown as a QR code by any route. It does not
appear in Export selection at all, it writes no log line, and its protocol is never named
anywhere on screen.

**প্রতিটি স্পর্শের উত্তর।** আগে ছোট-বড় অনেক বাটন, কার্ড, ট্যাব, চিপ, সুইচ আর লিস্টের সারিতে
চাপ দিলে কোনো সাড়া মিলত না। এখন প্রতিটিতে ছোট্ট tick শব্দ হয় আর পর্দায় সামান্য দেবে আবার
ফিরে আসে — যেগুলো হাতে আঁকা, সেগুলোতেও। Settings → General → **Sound effects** ও
**Haptic feedback** আলাদা করে বন্ধ করা যায়।

**Every touch answers.** Many buttons, cards, tabs, chips, switches and list rows used to
give no response at all when tapped. All of them now play a short tick and dip slightly
before settling back, including the hand-drawn surfaces that had no ripple. Turn them off
separately under Settings → General → **Sound effects** and **Haptic feedback**.

**পর্দা বদলালে আর লাফ দেয় না।** ট্যাব বদলালে এখন পর্দা যেদিক থেকে গিয়েছেন সেদিকেই সরে আসে,
নতুন পর্দা পুরো প্রস্থ জুড়ে ঢোকে, আর ফিরে এলে ঠিক উল্টোটা হয়। প্রতিটি পর্দার ভেতরের জিনিস
একটু দেরিতে উঠে আসে, তাই ঢোকার সময় খালি পর্দা দেখতে হয় না। Settings → General →
**Animations** থেকে সব বন্ধ করা যায়।

**No more jump cuts.** Switching tabs now slides in the direction you travelled; a pushed
screen travels the full width while the one behind it steps back, and going back mirrors it.
Each screen's contents rise a beat behind its container, so you never land on an empty frame.
Everything can be switched off under Settings → General → **Animations**.

**অ্যাপের নিজের শব্দ, এবার শোনা যায়।** শব্দটি আগে এমন চ্যানেলে বাজত যেটা অনেক ফোনে
Touch sounds বন্ধ থাকলেই চুপ হয়ে যেত, আর ক্লিপটি এত ছোট আর ক্ষীণ ছিল যে ফোনের স্পিকার তা
বাজাতেই পারত না। এখন শব্দ মিডিয়া স্ট্রিমে বাজে, ক্লিপটি নতুন ও স্পষ্ট, আর প্রতিটি শব্দ আলাদা
করে লোড হয়। ফোন silent বা vibrate মোডে থাকলে অ্যাপ নিজেই চুপ থাকে।

**The app's own sounds, now actually audible.** The tick used to play on a channel many
phones mute whenever Touch sounds is off, and the clip was so short and quiet a phone
speaker could not render it. It now plays on the media stream, the clip is a new and clearer
one, and each sound loads independently. In silent or vibrate mode the app stays quiet.

**লগ স্ক্রিন বন্ধ।** Debugging-এর জন্য রাখা Logs পর্দাটি সরিয়ে দেওয়া হয়েছে, আর ডায়াগনস্টিক
রিপোর্টেও আর কোনো লগ যায় না — কারণ সেই রিপোর্টই একমাত্র ফাইল যা ব্যবহারকারী নিজে শেয়ার করেন।

**Logs are gone.** The Logs screen kept for debugging has been removed, and the diagnostic
report no longer carries any log lines — that report is the one file a user shares, so
nothing about a session can travel inside it.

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
