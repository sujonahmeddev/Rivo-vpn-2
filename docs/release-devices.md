# Rivo VPN <!--TAG-->

প্রতিটি ফোনের ধরনের জন্য **আলাদা APK** দেওয়া আছে — কোনো zip নেই। নিজের ফোনের ধরন মিলিয়ে
একটি ফাইল ডাউনলোড করে সরাসরি ইনস্টল করুন।

Each CPU family has its **own APK** — there is no zip. Download the one match for your
phone and install it directly.

> **প্রথমে জেনে নিন আপনার ফোন কোনটি** · Not sure which one?
> **Settings → About phone** এ `CPU` / `Processor` দেখুন (অথবা `adb shell getprop ro.product.cpu.abi`)।
> Almost every phone sold since ~2017 is **arm64-v8a**.

## এই রিলিজে নতুন কী · What's new in <!--TAG-->

**১.১.৩১ — নতুন লোগো, স্ক্রোলেবল খালি-অবস্থা, নিচের বার মেরামত।** লঞ্চার (adaptive + legacy মাস্ক), থিম আইকন (Android ১৩+, এক-রং সিলুয়েট), স্প্ল্যাশ, নোটিফিকেশন স্মল আইকন ও হোম হেডার — সব জায়গায় এখন ব্র্যান্ড শিটের হালকা আইকন; নতুন মনোক্রোম সিলুয়েট brand sheet-এ থাকা সাদা লাইন-আর্ট টাইল থেকে তৈরি। Settings → **Messages** সেকশন expand করলে এখন ভেতরের কন্টেন্ট আসলেই দেখা যায় (আগে রচনা হয়ে ড্র হতো না — খালি সাদা বক্স)। Configs (ইমপোর্ট / কাস্টম / QR বাটন), History, Collection detail, Proxy Manager ও Export selection-এর খালি-অবস্থাগুলো এখন স্ক্রল করে, নিচের বার আর কিছু ক্লিপ করে না। সিস্টেম নেভিগেশন বার এখন অ্যাপের নিচের বারের ওপর চেপে বসে না — বার লুকিয়ে থাকে, স্ক্রিনের কিনারা থেকে সোয়াইপ দিলে সাময়িকভাবে দেখা যায়; কেন্দ্রের '+' বাটন পাতলা হয়েছে (৬৪→৫৬dp)। Tools গ্রিডের প্রথম সারি আর ক্লিপ হয় না; কার্ডের শিরোনাম এখন "Diagnostics" ("Connection Diagnostics" এঁটতো না)।

**1.1.31 — new logo, scrollable empty states, immersive navigation bar.** The light brand tile is now the artwork everywhere: launcher (adaptive & legacy masks), themed icons on Android 13+ (a one-color silhouette built from the white line-art tile on the brand sheet), splash, notification smallIcon and the Home header. Settings → **Messages** now actually renders its content when expanded — it composed but never painted, leaving a blank white box. The empty states on Configs (import / custom / QR buttons), History, collection details, Proxy Manager and the export picker are scrollable again, so the bottom bar no longer clips them. The system navigation bar no longer sits on the app's bottom bar: it hides, and edge swipes reveal it transiently; the centre '+' FAB is slimmer (64→56 dp). The Tools grid's first row is no longer clipped, and the card title is now "Diagnostics" ("Connection Diagnostics" did not fit).

**আগের রিলিজ থেকে সংক্ষেপে** · What also shipped in 1.1.30: the spec-compliance pass below.

**১.১.৩০ — স্পেক-মিলিয়ে চূড়ান্ত স্পর্শ।** Settings-এর অন/অফ সুইচটির নাম এখন স্পেকের ঠিক মতো **Export Message** (আগে ছিল "Show message when exporting"); একটি নতুন ইউনিট টেস্ট প্রমাণ করে যে fresh install-এ ডিফল্ট OFF; রিলিজ-নোট টেমপ্লেট আপডেট করা হয়েছে। মেসেজ সিস্টেমের সম্পূর্ণ ফিচার সেট ১.১.২৯-এর মতোই অক্ষুণ্ণ।

**1.1.30 — the final spec-compliance pass.** The ON/OFF switch in Settings now carries the specified name **Export Message** (it was "Show message when exporting"); a new unit test pins the fresh-install default to OFF; and the release-notes template was corrected. Everything from the Message System below is unchanged.

**RIVO মেসেজ সিস্টেম — একবার লিখুন, প্রতিটি এক্সপোর্টে সাথে যায়।** Settings → **Messages**-এ এখন একটি **Saved messages** লাইব্রেরি আছে — নিজের যেকোনো বার্তা (সাবস্ক্রিপশন নোট, সাপোর্টের লিংক, বিজ্ঞাপন) একবার পূর্ণ রিচ-টেক্সট এডিটরে লিখে সেভ করুন: **বোল্ড, ইটালিক, আন্ডারলাইন, স্ট্রাইকথ্রু, টেক্সট সাইজ, রঙ ও হাইলাইট, লিংক, অ্যালাইনমেন্ট (বামে/মাঝখানে/ডানে/জাস্টিফাইড), বুলেট ও নাম্বারড লিস্ট**সহ। এক্সপোর্টের সময় Export স্ক্রিন সেভ করা মেসেজগুলো প্রস্তাব করে; যেটি বেছে নেবেন সেটি ফাইলের সাথে **এনক্রিপ্টেড** অবস্থায় বেরিয়ে যায়। গ্রহীতারা ইমপোর্টের পরপরই মেসেজটি দেখতে পায়, এবং হোমে কানেক্ট থাকলেও আবার চোখে পড়ে। আগের সাধারণ প্রিসেটগুলো প্রথমবার ব্যবহারেই লাইব্রেরিতে মাইগ্রেট হয়ে যায় — লিংক ঠিক রেখে। Settings-এ **Export Message** বন্ধ করলে এক্সপোর্ট থেকে মেসেজ সেকশন পুরো বাদ; আগে পাঠানো ফাইলগুলোতে মেসেজ ফাইলের ভেতরেই থাকে, তাই সেগুলো বদলায় না।

**The RIVO Message System — write once, it rides along on every export.** Settings → **Messages** now holds a **Saved messages** library: write the notice you keep reusing (subscription note, support link, announcement) once in a full rich-text editor — **bold, italic, underline, strikethrough, font size, text colour and highlight, links, alignment (left / centre / right / justified) and bullet & numbered lists**. On export, the Export screen offers your saved messages; whichever you pick travels **encrypted inside the file**. Recipients see the message right after importing — and again on Home whenever they are connected. Legacy plain-text presets migrate into the library automatically the first time, with links kept intact. Turn off **Export Message** in Settings and the message section disappears from the export flow; files already sent keep theirs, because the message lives inside the file.

**আগের রিলিজ থেকে সংক্ষেপে** · What also shipped in 1.1.28: the SSH module below.

**SSH মডিউল — স্পেসিফিকেশন-মিলিয়ে পূর্ণ করে দেওয়া হলো।** এই রিলিজে SSH মডিউলটি একটি পূর্ণাঙ্গ
নিরীক্ষা (audit) ও মেরামত হলো। **Payload** এখন প্রতিটি ট্রান্সপোর্ট মোডেই কাজ করে — Proxy Type = None,
HTTP, SOCKS4, SOCKS5, TLS সহ বা ছাড়া — ট্রান্সপোর্ট স্তরগুলো প্রতিষ্ঠিত হওয়ার পরে Payload পাঠানো হয়
এবং SSH শুরু হওয়ার আগে এর প্রতিক্রিয়া যাচাই করা হয় (আগে Direct/SOCKS মোডে Payload নীরবে অগ্রাহ্য
হতো)। **অজানা প্লেসহোল্ডার** (যেমন নিজস্ব সার্ভারের মার্কার) অপরিবর্তিত পাঠানো হয় — ডিলিট বা রিজেক্ট
নয়। **খালি Payload + ক্রেডেনশিয়াল দেওয়া HTTP প্রোক্সি** হলে ডিফল্ট CONNECT স্বয়ংক্রিয়ভাবে
`Proxy-Authorization` পাঠায় (আগে ৪০৭ দিয়ে ব্যর্থ হতো)। এডিটরে নতুন **Response Position** সিলেক্টর
(কেবল `pre_request` — যেটির বাস্তব ইমপ্লিমেন্টেশন আছে) এবং Payload/Response Status সবসময় দৃশ্যমান।

**SSH module — brought in line with its specification.** This release completes an audit and
repair of the SSH module. **Payload** now works in every transport mode — Proxy Type None,
HTTP, SOCKS4, SOCKS5, with or without TLS — sent after the transport layers are established,
with its response validated before SSH starts (previously a payload was silently ignored on
direct and SOCKS connections). **Unknown placeholders** — including markers belonging to your
own injection endpoint — are transmitted literally instead of being rejected. An **HTTP proxy
with credentials and a blank payload** now gets `Proxy-Authorization` on the default CONNECT
instead of a guaranteed 407. The editor gains a **Response Position** selector (only
`pre_request` — the one implemented position), a canonical field order, and Payload/Response
Status are always visible. Everything remains backward-compatible with 1.1.27 configurations.

**আগের রিলিজ থেকে সংক্ষেপে** · What also shipped in 1.1.27: SSH Proxy Manager below.

**SSH Proxy Manager — একবার সেভ করলে বারবার লাগে না।** Settings থেকে **Proxy Manager**-এ
নিজের প্রক্সি (HTTP / SOCKS4 / SOCKS5, ইউজারনেম/পাসওয়ার্ডসহ) একবার সেভ করুন — SSH কনফিগগুলো
এখন আর প্রক্সির পাসওয়ার্ড inline রাখে না, শুধু রেফারেন্স রাখে। একই প্রক্সি অনেক কনফিগে বসে;
পরে পাসওয়ার্ড বদলাতে হলে শুধু একটি রেকর্ড বদলালেই সবাই আপডেট। রেকর্ডের পাসওয়ার্ড ডিভাইসে
এনক্রিপ্টেড অবস্থায় থাকে। **.rivo এক্সপোর্টে** শুধু যে প্রক্সিগুলো আসলে রেফারেন্স করা হয় সেগুলোই
সাথে যায়; ইমপোর্ট করার সময় একই প্রক্সি ফিঙ্গারপ্রিন্ট মিলিয়ে এক হয়, রেফারেন্স ঠিক করে রিরাইট
হয়, অব্যবহারযোগ্য রেফারেন্স বাদ যায়। **১.১.২৬ থেকে আপগ্রেড করলে** পুরনো inline প্রক্সি মানগুলো
app চালুর সময় একবার স্বয়ংক্রিয়ভাবে রেকর্ডে মাইগ্রেট হয়ে যায় — কোনো কনফিগের মাইগ্রেশন অংশে
ব্যঘাত ঘটলে সেই কনফিগ অবিকল থাকে, লক করা ফাইল ছোঁয়া হয় না, এবং একাধিকবার চালালেও দ্বিগুণ
হয় না। সংযোগ ব্যর্থ হলে ব্যর্থতার স্তর জানানো হয়: প্রক্সি রেজলভ, TCP, TLS, প্রক্সির সাথে
হ্যান্ডশেক, HTTP payload, প্রক্সির প্রতিক্রিয়া যাচাই, SSH handshake, হোস্ট কী যাচাই,
অথেন্টিকেশন, লোকাল forwarder — আর লগে লেখা থাকে `Failed at <stage>`, যাতে কী ভাঙল বোঝা যায়।

**SSH Proxy Manager — save once, use everywhere.** Save your proxies (HTTP / SOCKS4 / SOCKS5,
with username and password) once under **Settings → Proxy Manager** — SSH configs no longer
carry inline proxy credentials, only a reference. One record can sit behind many configs;
rotate the password in one place and every config follows. Record passwords stay encrypted at
rest on the device. A **.rivo export** only carries the proxies its configs actually reference;
on import, matching proxies are merged by content fingerprint, references are rewritten
correctly, and dangling references are dropped. **Upgrading from 1.1.26** moves the old inline
values onto saved records automatically at app start — one config failing never touches another,
locked files are left alone, and running the migration twice changes nothing. When a connection
fails you are told which layer failed — proxy resolution, TCP, TLS, proxy negotiation, HTTP
payload, proxy response check, SSH handshake, host-key verification, authentication, or the
local forwarder — and the log records `Failed at <stage>` so the failure layer is never silent.

**আগের রিলিজ থেকে সংক্ষেপে** · What also shipped in 1.1.26: the Advanced SSH tunnel below.

**অ্যাডভান্সড SSH টানেল — এখন এটা আসল।** SSH কনফিগে আগে শুধু Address, Port, Username আর
Password থাকত। এখন এডিটরে একটি আলাদা অংশ যোগ হয়েছে: **Payload** —
সেখানে যা HTTP অনুরোধ লিখবেন সেটাই সকেটে পাঠানো হয়, `[host_port]`, `[host]`, `[port]`-এর মতো
প্লেসহোল্ডার আসল ঠিকানা দিয়ে বদলে যায় (কোথাও প্লেসহোল্ডারের লেখা যেমন আছে তেমন যায় না)।
**Proxy Type** (None / HTTP / SOCKS4 / SOCKS5) বেছে নিলে প্রোক্সির সাথে সত্যিকারের হ্যান্ডশেক হয় —
HTTP হলে Payload-এর সাথে `CONNECT` পাঠানো হয়, SOCKS5 হলে ইউজারনেম/পাসওয়ার্ড সাপোর্টসহ,
SOCKS4a হোস্টনামও চিনে। **TLS Type = TLS** দিলে SSL হ্যান্ডশেক হয়, SNI সেট করা হয় এবং সার্ভারের
সার্টিফিকেট যাচাই করা হয় (ডিফল্ট চালু; "Do not verify" কেবল নিজ দায়িত্ব বুঝে বেছে নেওয়ার জন্য)।
সব ফিল্ড দরকারমতোই দেখা যায় — Proxy Type=None হলে প্রোক্সি ফিল্ড দেখা যাবে না। সংযোগ ব্যর্থ হলে
ঠিক কী ব্যহত হয়েছিল তা জানানো হয়: DNS, প্রোক্সির জবাব (407/403/405/502), TLS সার্টিফিকেট,
SOCKS-এর ত্রুটি — কোনোটারই সাধারণ "সংযোগ ব্যর্থ" বলা হয় না।

**The Advanced SSH tunnel is real now.** The SSH editor used to take only Address, Port,
Username and Password. It now carries a full advanced-tunnel section: **Payload** — whatever
HTTP request you write there is sent to the socket with `[host_port]`, `[host]`, `[port]`
placeholders substituted for the real values (so placeholder text is never transmitted);
**Proxy Type** (None / HTTP / SOCKS4 / SOCKS5) runs a real proxy handshake — HTTP sends the
CONNECT payload, SOCKS5 supports username/password authentication, and SOCKS4a understands
hostnames without resolving them locally; **TLS Type = TLS** performs a real SSL handshake with
SNI set and the server certificate verified by default ("Do not verify" exists, but it is an
explicit opt-in only). Fields appear only when they apply — pick Proxy Type = None and the proxy
fields disappear. When a connection fails you are told what failed — DNS, the proxy's answer
(407/403/405/502), the TLS certificate, SOCKS — never a bare "connection failed".

**অবশ্যই জানা থাকতে হবে**: এগুলো এখনো **CI-তে (কম্পাইল, ইউনিট টেস্ট, Lint) যাচাই করা** — কোনো প্রকৃত
ফোন/এমুলেটরে রিয়েল সার্ভারের বিরুদ্ধে চালানো হয়নি। ১.১.২৬→১.১.২৭ মাইগ্রেশন একবারের মতো ও
স্বয়ংক্রিয়; লক করা কনফিগ মাইগ্রেশন বাদ দেয়। Payload-এর response position শুধু
`pre_request` — Payload পাঠানোর পর উত্তর যাচাই হয়, তারপর SSH শুরু হয়। আপনি নিজের সার্ভারে
যাচাই করুন এবং সমস্যা জানালে রিপোর্ট করুন।

**Known limit:** these paths are verified on CI only (compile + unit tests + Lint against
loopback harnesses) — never end-to-end on a physical device against a real server. The 1.1.26
→ 1.1.27 migration is one-time and automatic; locked configs are skipped. The payload's
response position implements only `pre_request`: the response is read and validated before the
SSH handshake starts. Please test with your own server and report back.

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
