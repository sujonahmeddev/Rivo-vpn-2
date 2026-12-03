# Rivo VPN <!--TAG-->

প্রতিটি ফোনের ধরনের জন্য **আলাদা APK** দেওয়া আছে — কোনো zip নেই। নিজের ফোনের ধরন মিলিয়ে
একটি ফাইল ডাউনলোড করে সরাসরি ইনস্টল করুন।

Each CPU family has its **own APK** — there is no zip. Download the one match for your
phone and install it directly.

> **প্রথমে জেনে নিন আপনার ফোন কোনটি** · Not sure which one?
> **Settings → About phone** এ `CPU` / `Processor` দেখুন (অথবা `adb shell getprop ro.product.cpu.abi`)।
> Almost every phone sold since ~2017 is **arm64-v8a**.

## এই রিলিজে নতুন কী · What's new in <!--TAG-->

**সব জায়গায় স্পর্শের অনুভূতি।** আগে অ্যাপের অনেক জায়গায় কিছু চাপলে কোনো সাড়া মিলত না।
এখন প্রতিটি বাটন, কার্ড, ট্যাব, সুইচ, ডায়ালগ আর লিস্ট আইটেম চাপলে ছোট করে দেবে এবং ফিরে
আসবে, আর স্ক্রিন বদলালে হঠাৎ লাফ না দিয়ে ঢুকে আসবে। Settings → General → **Animations** থেকে বন্ধ করা যায়।

**Every touch answers.** Many places in the app used to give no response at all when
tapped. Now every button, card, tab, switch, dialog and list item scales down and settles
back, and screens glide in instead of jumping. Turn it off under Settings → General →
**Animations**.

**অ্যাপের নিজের শব্দ।** এখন স্পর্শে ছোট tick, সংযোগ হলে একটি সংকেত এবং ব্যর্থ হলে অন্য একটি
সংকেত বাজে। শব্দগুলো এই অ্যাপের জন্যই বানানো — কোনো লাইসেন্স নেই, কোনো ইন্টারনেট লাগে না।
শব্দের সাথে হাত কাঁপুনিও মেলে। ফোন silent বা vibrate মোডে থাকলে অ্যাপ নিজেই শব্দ বন্ধ রাখে।

**The app has a voice.** A short tick on touch, one tone when the tunnel comes up, a
different one when it fails. The sounds are made for this app — no licence, no network.
Haptics match them. In silent or vibrate mode the app stays quiet on its own.

**আলাদা করে বন্ধ করা যায়।** Settings → General-এ **Sound effects** ও **Haptic feedback**
আলাদা আলাদা বন্ধ করা যায়; **Sound on connect** ও **Sound on failure**-এরও নিজস্ব সুইচ আছে। নোটিফিকেশনেও আলাদা চ্যানেল: সংযোগের
অবস্থা চুপচাপ, আর সতর্কতা শব্দ ও কাঁপনসহ।

**Switched one by one.** Under Settings → General, **Sound effects** and **Haptic feedback**
turn off independently, and **Sound on connect** and **Sound on failure** have their own
switches. Notifications use
separate channels: status stays silent, alerts get sound and vibration.

**একটাই ব্যর্থতার জায়গা।** Home-এ ব্যর্থ হলে আগে দুটি আলাদা লাল বার্তা দেখা যেত; এখন শুধু
স্ট্যাটাস কার্ডটিই থাকে — বন্ধও করা যায় না, আর আবার সংযোগ করলেই নিজে থেকে সরে যায়।

**One failure surface.** A failure on Home used to show two separate red messages; now the
status card is the only one — it cannot be dismissed, and it clears itself when you
connect again.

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
