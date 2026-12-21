# Activity and Checkpoint Report

## ۱. چک‌پوینت کامل درخواست کاربر و نقشه تصمیم‌گیری مرحله‌به‌مرحله (Master Checkpoint)

### خلاصه درخواست کاربر
1. **ریپوی هدف کاربر:** `https://github.com/alisport1384/ARN4` (پروژه BigRocket که هسته Aether درون آن یکپارچه شده است).
2. **ریپوی مرجع آپ‌استریم:** `https://github.com/QW-AI-Code/Aether` و صفحه ریلیزهای آن (`v1.7.0-build.26` نسبت به نسخه پایه قبلی پروژه یعنی `v1.6.0-build.25`).
3. **اعمال تغییرات جدید هسته و لایه Aether:** استخراج دقیق تمام تغییرات میان نسخه پایه قبلی پروژه و آخرین ریلیز آپ‌استریم (`v1.7.0-build.26` - کامیت `d957246`) و اعمال آن‌ها در `ARN4`.
4. **شرط حیاتی عدم اختلال در اتصال:** بررسی تک‌تک تغییرات با **مثال نقض (Counterexample)** در برابر معماری اختصاصی BigRocket (شامل زنجیره دو رادیویی Bonding، `AddressTunnel`، `VirtualSeparator`، `PsiphonHop`، `XrayPsiphonHop`، `UpstreamSupervisor` و هر ۵ حالت مسیریابی `Direct`, `Direct+Aether`, `Direct+Xray`, `Direct+Aether+Xray`, `Direct+Xray+Aether`) تا هیچ تغییری باعث قطع یا اختلال اتصال نشود.
5. **بررسی ویژگی‌های جدید Aether 1.7.0:** تحلیل تک‌تک ویژگی‌های جدید اضافه‌شده در Aether تا نسخه `1.7.0`، آزمون رد با مثال نقض، افزودن تمام ویژگی‌های سازگار و مستندسازی دقیق علت تأیید یا رد هر مورد.
6. **پوش برای ۲ معماری و سبز شدن بیلد CI:** پوش نهایی به `alisport1384/ARN4` برای هر دو معماری `arm64-v8a` و `armeabi-v7a` و صبر کردن تا اتمام کامل پایپ‌لاین GitHub Actions و سبز شدن بیلد بدون هیچ خطایی.

### نقشه تصمیم‌گیری مرحله‌به‌مرحله (Step-by-Step Decision Plan)
- **مرحله ۱ (تکمیل شد):** جستجوی کامل وب در ریپو، ریلیزها و Changelog پروژه `QW-AI-Code/Aether` و بررسی وجود فایل قبلی `Activity and Checkpoint` در پروژه.
- **مرحله ۲ (تکمیل شد):** کالبدشکافی دقیق تفاوت‌های کد بین `ARN4`، نسخه پایه آپ‌استریم (`v1.6.0-build.25` / `249cc90`) و نسخه جدید آپ‌استریم (`v1.7.0-build.26` / `d957246`) در هر دو بخش Rust (`native/aether`) و Kotlin/Android (`studio.cluvex.aether` و `com.bigrocket`) و اسکریپت‌های بیلد (`scripts/`) + بازرسی باینری APKهای رسمی `v1.7.0-build.26`.
- **مرحله ۳ (تکمیل شد):** جستجوی وب تکمیلی برای هر تغییر حساس (آپدیت‌های امنیتی RustSec در `Cargo.lock`، رفتار `ConnectivityManager.activeNetwork` هنگام فعال بودن `VpnService`، و قواعد اسکن و جایگزینی Clean IP کلودفلر در لینک‌های VLESS/VMess/Trojan) و آزمون رد با **مثال نقض (Counterexample)** برای تک‌تک تغییرات و ویژگی‌ها.
- **مرحله ۴ (تکمیل شد):** اعمال تغییرات تأییدشده هسته (`native/aether`)، استیجر باینری (`stage-prebuilt-natives.sh`)، پچر امنیتی (`patch-engine-dependencies.py`)، لایه Embedded Aether و ویژگی‌های جدید سازگار، به همراه تست‌های واحد جامع JUnit.
- **مرحله ۵ (تکمیل شد):** بررسی استاتیک کامل سینتکس، ایمپورت‌ها، سازگاری `minSdk = 24` و توازن لکسیکال تمام ۲۷ فایل Kotlin، اسکریپت‌های Bash/Python و XMLها پیش از پوش.
- **مرحله ۶ (تکمیل شد):** پوش تغییرات روی `alisport1384/ARN4` برای هر ۲ معماری (`arm64-v8a` و `armeabi-v7a`)، مانیتورینگ لحظه‌به‌لحظه GitHub Actions تا سبز شدن کامل بیلد بدون خطا (`Run #47428741886`) و انتشار ریلیز امضاشده `v1.7.0-aether-b11`.

---

## ۲. گزارش فعالیت‌ها (Activity Log)

### فعالیت ۱: بررسی اولیه فضای کاری و جستجوی وب روی ریلیزهای Aether
- **بررسی فایل قبلی:** فضای کاری `/home/user` و کل درخت فایل‌های `alisport1384/ARN4` بررسی شد؛ هیچ فایل گزارشی با عنوان `Activity and Checkpoint` از قبل وجود نداشت، بنابراین این فایل ایجاد شد.
- **یافته‌های قطعی جستجوی وب (`QW-AI-Code/Aether`):**
  1. نسخه قبلی هسته در `ARN4` بر پایه ریلیز `v1.6.0-build.25` (کامیت `249cc90` مورخ ۳۰ اکتبر ۲۰۲۶) بوده، اما لایه اندروید `studio.cluvex.aether` در `ARN4` روی نسل `1.2.6` باقی مانده بود!
  2. آخرین ریلیز رسمی آپ‌استریم، **`v1.7.0-build.26`** (کامیت `d957246` مورخ ۲۶ نوامبر ۲۰۲۶، نسخه اپ `1.7.0`، کد نسخه `20`، هسته موتور `2.4.0`) است.
- **وضعیت:** **تأیید شد**.

### فعالیت ۲: کالبدشکافی دقیق کد، معماری BigRocket و بازرسی باینری APKهای `v1.7.0-build.26`
- **مقایسه دقیق درخت سورس Rust (`native/aether`):**
  - با مقایسه خط‌به‌خط `ARN4/native/aether` با `v1.6.0-build.25` و `v1.7.0-build.26` اثبات شد که `ARN4` دقیقاً دارای موتور Rust هسته `2.4.0` از `1.6.0` است و تنها تفاوت کد سورس Rust در `v1.7.0-build.26` پچ حیاتی **`identity-not-utf8` در `native/aether/aether/src/config.rs`** است (قرنطینه فایل هویت خراب به `corrupt.toml` و بازتولید هویت سالم به جای خروج ۰.۴ ثانیه‌ای موتور).
  - همچنین بررسی `native/aether/aether/build.rs` نشان داد که فایل `PATCHLEVEL` در ریشه `ARN4` وجود نداشت و باعث حک شدن `AETHER-BUILD-STAMP:unstamped` در `libaether.so` می‌شد؛ افزودن `PATCHLEVEL` (`1.7.0`) این نقص را برطرف می‌کند.
  - بررسی `Cargo.lock` در هر دو ریپو نشان داد هر ۱۱ پکیج هدف `scripts/patch-engine-dependencies.py` در `ARN4` و آپ‌استریم کاملاً یکسان هستند.
- **بازرسی مستقیم APKهای منتشرشده در ریلیز `v1.7.0-build.26`:**
  - هر دو فایل `Aether-1.7.0-arm64-v8a.apk` و `Aether-1.7.0-armeabi-v7a.apk` دانلود و استخراج شدند: تمام کتابخانه‌های بومی (`libaether.so`, `libc++_shared.so`, `libpsiphon.so`, `libxray.so` و غیره) و `assets/server_entries.txt` (۱,۱۵۲,۳۲۹ بایت) در هر دو معماری موجودند و `libpsiphon.so` با کامپایلر رسمی `go1.26.3` ساخته شده است (بدون باگ پنیک ساختار TLS).
- **کشف شکاف معماری критиک در `EmbeddedAetherRuntime.kt`:**
  - بررسی سورس `native/aether/aether/src/lib.rs` (خط ۱۶۶ تا ۳۳۵) اثبات کرد که `libaether.so` سوکت `127.0.0.1:1819` را در ۰.۳ ثانیه اول اجرا (`Listeners::bind`) **پیش از** اسکن و هندشیک تانل باز می‌کند، اما تا زمان برقراری واقعی تانل، هیچ اتصال SOCKS5 را سرویس نمی‌دهد (`[+] socks5 server listening on 127.0.0.1:1819`).
  - در نتیجه، در `ARN4` فعلی، `PortProbe.awaitOpen(1819)` در ثانیه ۰.۳ موفق می‌شد، مهلت ۶۰ تا ۳۰۰ ثانیه‌ای `STARTING` دور ریخته می‌شد و موتور در حال اسکن پس از تنها ۳۰ ثانیه توسط بودجه `VERIFYING` کشته می‌شد!
- **وضعیت:** **تأیید شد**.

### فعالیت ۳: جستجوی وب تکمیلی و آزمون رد با مثال نقض (Counterexample Validation)

پیش از اعمال هر تغییر، جستجوی وب انجام شد و هر تصمیم در برابر **مثال نقض** آزموده شد:

#### الف) تغییرات و ویژگی‌های تأییدشده (و اصلاح‌شده با مثال نقض)

| شناسه | تغییر / ویژگی جدید Aether 1.7.0 | آزمون مثال نقض (Counterexample) | نتیجه و نحوه پیاده‌سازی امن در `ARN4` |
|---|---|---|---|
| **C1** | ارتقای `scripts/stage-prebuilt-natives.sh` به `v1.7.0-build.26` + افزودن `PATCHLEVEL` (`1.7.0`) | **مثال نقض:** اگر ریلیز `v1.7.0-build.26` فاقد `libpsiphon.so` یا `server_entries.txt` برای `armeabi-v7a` بود، بیلد CI در مرحله `Verify natives` شکست می‌خورد. -> با دانلود و بازرسی مستقیم هر دو APK رد شد (هر دو کامل و با Go 1.26.3 هستند). | **تأیید شد:** تگ پیش‌فرض به `v1.7.0-build.26` ارتقا می‌یابد و `PATCHLEVEL` اضافه می‌شود. |
| **C2** | پچ Rust `identity-not-utf8` در `config.rs` + `IdentityVault` (بررسی UTF-8 و قرنطینه فایل خراب) + `KeyVault` | **مثال نقض ۱:** آیا نام کلید Keystore در `KeyVault` (`aether_file_vault_v1`) با کلیدهای فعلی `ARN4` (`aether_secret_v1` و `bigrocket_config_key_v1`) تداخل دارد؟ -> بررسی کد نشان داد هر سه کاملاً مجزا هستند.<br>**مثال نقض ۲:** اگر در تست واحد JVM یا رام سفارشی `AndroidKeyStore` در دسترس نباشد چه؟ -> `IdentityVault` در صورت عدم دسترسی به Keystore، فایل TOML معتبر UTF-8 را دست‌نخورده روی دیسک نگه می‌دارد و هرگز هویت سالم را پاک نمی‌کند. | **تأیید شد:** پچ `config.rs` + `KeyVault.kt` + `IdentityVault.kt` اضافه و در `EmbeddedAetherRuntime` پیش و پس از اجرای موتور فراخوانی می‌شود. |
| **C3** | افزودن `scripts/patch-engine-dependencies.py` در `scripts/build-natives.sh` برای رفع ۱۱ هشدار امنیتی RustSec | **مثال نقض:** اگر `cargo update --precise` نسخه‌ای ناسازگار با MSRV یا `Cargo.toml` درخواست کند، بیلد Rust در CI می‌شکند. -> با جستجوی وب روی RustSec و بررسی `Cargo.lock` اثبات شد هر ۱۱ نسخه دقیقاً پچ‌های semver-compatible تست‌شده در CI رسمی `v1.7.0-build.26` هستند. | **تأیید شد:** اسکریپت `patch-engine-dependencies.py` پیش از `cargo ndk build` اجرا می‌شود و پس از نصب `.so` دایرکتوری حجیم `target` پاک‌سازی می‌شود تا دیسک CI پر نشود. |
| **C4** | ارتقای `AetherProcess.kt` (افزودن `LD_LIBRARY_PATH`، رهگیری `isServing`، بافر حلقه‌ای `recentEngineLines` و قفل تک‌فراخوانی `releaseEngine`) | **مثال نقض کشف‌شده در کد (`RUST_LOG`):** در `PsiphonHop.env()` متغیر `RUST_LOG="warn,aether::psiphon=info"` تنظیم می‌شد! طبق `lib.rs:101` وقتی `RUST_LOG` ست شود، فیلتر پیش‌فرض از کار می‌افتد و ماژول `aether::socks` در سطح `warn` ساکت می‌شود؛ در نتیجه لاگ `[+] socks5 server listening on` هرگز چاپ نمی‌شد و `EngineReadiness` روی پولینگ کور ۲ ثانیه‌ای می‌افتاد! | **مثال نقض برطرف و تأیید شد:** در `PsiphonHop.env()` و `AetherProcess.kt` صراحتاً `aether::socks=info` (و حفظ لاگ‌های تشخیصی موتور برای `DpiBrain`) تضمین می‌شود تا `isServing` در ~۱۵۰ میلی‌ثانیه فعال شود. |
| **C5** | جایگزینی `PortProbe.awaitOpen` با **`EngineReadiness.kt`** و جایگزینی تست شکننده Geo-IP با **`LiveDataProof.kt`** + واکشی غیرمسدودکننده IP خروج | **مثال نقض ۱:** در حالت `PsiphonHop`، پورت ورودی زنجیره `1821` است نه `1819`! اگر فقط `1819` تست شود، سایفون هنوز وصل نشده ترافیک ارسال می‌شود.<br>**مثال نقض ۲:** اگر بودجه کلی `UpstreamSupervisor.CHAIN_BUDGET_MS` همان ۱۸۰ ثانیه بماند، مرحله سایفون (`READY_SECS = 300s`) یا نردبان چندمرحله‌ای در دقیقه ۳ وسط کار کشته می‌شود! | **هر دو مثال نقض برطرف و تأیید شدند:**<br>۱) ابتدا `EngineReadiness.await` روی `:1819` آماده شدن تانل پایه Aether را ثابت می‌کند؛ اگر `PsiphonHop` فعال باشد، سپس `PsiphonHop.awaitReady` روی `:1821` منتظر پیام آمادگی سایفون می‌ماند و در پایان `LiveDataProof.prove` دقیقاً روی پورت خروجی فعال (`activePort`: یعنی `1821` با سایفون یا `1819` بدون سایفون) عبور واقعی داده HTTP را ثابت می‌کند!<br>۲) در هر پله نردبان، `phase.set(STARTING, deadline)` تمدید می‌شود و `CHAIN_BUDGET_MS` در `UpstreamSupervisor` به `360_000L` (۶ دقیقه) افزایش می‌یابد. |
| **C6** | افزودن **`DpiBrain.kt`** + بازنویسی **`SmartAuto.kt`** (پراب واقعی QUIC و تشخیص سیم‌کارت ایران در گوشی‌های دو سیم‌کارته) + **`SmartPlusPlan.kt`** + **`SmartPlusMemory.kt`** + **`NetworkIdentity.kt`** + فالبک ۳ مرحله‌ای دستی (`directPlan`) و زنجیره‌ای (`customUpstreamPlan`) | **مثال نقض ۱ (مسابقه موازی ۲ موتور در BigRocket):** در Aether مستقل، `connectSmartPlus` دو پروسه `libaether.so` هم‌زمان اجرا می‌کند و بعد برنده را می‌کشد و پروسه سوم را بالا می‌آورد! در BigRocket اگر دو پروسه با `--psiphon` هم‌زمان اجرا شوند، هر دو روی `--psiphon-bind 127.0.0.1:1821` بایند می‌کنند و با `EADDRINUSE` کرش می‌کنند، به علاوه جدول سوکت `BondingSocksServer` را دو برابر اشباع می‌کنند و کشتن تانل برنده در اینترنت ناپایدار ایران باعث از دست رفتن گیت‌وی سالم می‌شود!<br>**مثال نقض ۲ (`NetworkIdentity` زیر VPN فعال):** جستجوی وب روی `ConnectivityManager.activeNetwork` نشان داد وقتی `BigRocketVpnService` فعال است، `activeNetwork` ممکن است اینترفیس `TRANSPORT_VPN` را برگرداند و همه شبکه‌های Wi-Fi/Cellular کلید یکسان بگیرند یا `onMobileData` به اشتباه `false` شود!<br>**مثال نقض ۳ (`Direct + Xray + Aether`):** وقتی `xrayChained == true` است، Aether از درون Xray (فقط TCP) عبور می‌کند؛ اجرای پله‌های UDP در این حالت بی‌معنی است. | **هر سه مثال نقض برطرف و تأیید شدند:**<br>۱) به جای اجرای ۲ پروسه هم‌زمان و کشتن برنده، **نردبان هوشمند تطبیقی تک‌پروسه‌ای (Adaptive Smart Ladder)** با همان منطق دقیق ۱.۷.۰ (`SmartPlusMemory` -> پله اول بر اساس نوع شبکه/سیم‌کارت -> تحلیل زنده `DpiBrain` و ترک زودهنگام ۷ ثانیه‌ای پله UDP مسدود -> بازچینی پویای پله‌ها با `DpiBrain.adaptLadder` -> حفظ بلافاصله اولین موتور اثبات‌شده بدون قطع مجدد تانل!) پیاده‌سازی می‌شود.<br>۲) در `NetworkIdentity` و `SmartAuto`، ابتدا شبکه فیزیکی دارای `NET_CAPABILITY_NOT_VPN` استخراج می‌شود تا وجود تانل VPN هرگز تشخیص Wi-Fi / داده موبایل را مختل نکند.<br>۳) وقتی `xrayChained == true` است، دقیقاً پلن دو مرحله‌ای `customUpstreamPlan` (`MASQUE + h2` ابتدا اسکن سریع `TURBO` و سپس `scanMode` کاربر) اجرا می‌شود. |
| **C7** | گزینه‌های جدید هسته `2.4.0` در `Profile.kt`, `ProfileStore.kt`, `Tls24Options.kt` و `AdvancedPanel.kt` (`GoolMode`, `echConfig`, `fastEndpointOnly`, `tlsVerify`, `apiAddress`, `tlsCiphers`, `disableGrease`, `Tls24Options`) + کارت `SmartGateCard` | **مثال نقض:** اگر کاربر قبلی `ARN4` تنظیمات پیش‌فرض داشته باشد، آیا گزینه جدیدی آرگومان ناخواسته به `libaether.so` اضافه می‌کند؟ -> خیر! تمامی گزینه‌های جدید در حالت پیش‌فرض هیچ فلگ اضافی ارسال نمی‌کنند (`echConfig=""` همان `--ech auto` قبلی، `fastEndpointOnly=false` بدون محدودیت RTT، `Tls24Options` خالی بدون env اضافه) و تمام تست‌های `PsiphonHopTest` حفظ می‌شوند. | **تأیید شد:** تمامی گزینه‌های هسته `2.4.0` با اعتبارسنجی دقیق (`Tls24Options`) به مدل، ذخیره‌ساز و پنل تنظیمات پیشرفته اضافه می‌شوند. |
| **C8** | اسکنر **IP تمیز کلودفلر (`CleanIpScanner.kt`)** یکپارچه با بخش کانفیگ Xray در `MainActivity` | **مثال نقض کشف‌شده در جستجوی وب (`v74all/cloudflare-clean-ip-hunter`):**<br>۱) کانفیگ‌های `REALITY` یا `Shadowsocks`/`WireGuard` پشت CDN کلودفلر نیستند؛ جایگزینی آدرس آن‌ها با IP کلودفلر کانفیگ را خراب می‌کند!<br>۲) اگر در لینک `vless://uuid@sub.domain.com:443?security=tls&type=ws` پارامترهای `sni` و `host` خالی بوده باشند و فقط `sub.domain.com` با IP تمیز جایگزین شود، Xray آدرس IP را به عنوان SNI می‌فرستد و کلودفلر اتصال را رد می‌کند! | **هر دو مثال نقض برطرف و تأیید شدند:** ابزار جدید `XrayCleanIpUpdater` نوشته می‌شود که:<br>۱) لینک‌های `reality` و غیر-CDN را تشخیص داده و از بازنویسی آن‌ها خودداری می‌کند (صرفاً امکان کپی IP تمیز را می‌دهد)؛<br>۲) در لینک‌های سازگار (`vless://`, `vmess://`, `trojan://`) هنگام جایگزینی دامنه با IP تمیز، دامنه اصلی را به صورت خودکار در `sni` و `host` تثبیت (Pin) می‌کند و پیش از ذخیره با `XrayConfigBuilder.build` صحت کامل کانفیگ را تست می‌کند! |
| **C9** | تشخیص رد بی‌صدای مجوز VPN در اندروید (`MainActivity.kt` — فیکس Galaxy S24 / Always-on VPN در Aether 1.7.0) | **مثال نقض:** اگر خود کاربر پنجره مجوز VPN را پس از چند ثانیه لغو کند، نباید به اشتباه پیام «مسدودی توسط سیستم» ببیند. -> زمان پاسخ `VpnService.prepare` اندازه‌گیری می‌شود: فقط پاسخ‌های زیر ۳۵۰ میلی‌ثانیه به عنوان رد خودکار سیستم (Always-on VPN دیگر) تشخیص داده شده و دیالوگ راهنما با دکمه مستقیم `Settings.ACTION_VPN_SETTINGS` نمایش داده می‌شود. | **تأیید شد:** بدون کوچک‌ترین اثر روی مسیر عادی اتصال (`RESULT_OK`) اضافه می‌شود. |

#### ب) ویژگی‌های ردشده از Aether مستقل (همراه با دلیل قطعی و مثال نقض)

1. **جایگزینی `BigRocketVpnService` و صفحه اصلی BigRocket با `AetherVpnService`، `CustomConfigsPage`، `ChainBuilder` و چت هوش مصنوعی (`AiChatScreen`):**
   - **دلیل رد (مثال نقض):** هسته اصلی BigRocket تجمیع دو رادیویی هم‌زمان (`Wi-Fi + Cellular` در `BondingSocksServer`)، شتاب‌دهنده `AddressTunnel`، تفکیک‌گر `VirtualSeparator` و موتور Xray اختصاصی BigRocket است. سرویس مستقل `AetherVpnService` تک‌مسیره است و جایگزینی آن کل معماری Bonding و ۵ زنجیره BigRocket را از بین می‌برد.
2. **حالت‌های Tor-Only و Tor-Reverse (`--tor-only`, `--tor-reverse`, `libpt-lyrebird.so`):**
   - **دلیل رد (مثال نقض):** بیلد `ARN4` در `scripts/build-natives.sh` موتور Rust را بدون فیچر اختیاری `tor` کامپایل می‌کند (که از افزودن ~۳۲ مگابایت حجم باینری، ۲۰ دقیقه زمان کامپایل CI و وابستگی آسیب‌پذیر `libsqlite3-sys` در `RUSTSEC-2026-0459` جلوگیری می‌کند). افزودن گزینه‌های Tor در UI به باینری فاقد فیچر `tor` باعث خروج آنی موتور با خطای آرگومان ناشناخته می‌شود.
3. **فرمت باینری اختصاصی NPVS v5 و `libxray-pinned.so`:**
   - **دلیل رد (مثال نقض):** BigRocket دارای پارسر و بیلدر مستقل Xray (`XrayConfigBuilder`, `XrayConfigStore`, `EmbeddedXrayRuntime`) و تک‌باینری `libxray.so` است و در `MainActivity.readXrayConfigFile` صراحتاً فایل‌های باینری NPVS را رد می‌کند. افزودن وابستگی به `libxray-pinned.so` مرحله `verify` بیلد را می‌شکند.

### فعالیت ۴: پیاده‌سازی کامل تغییرات هسته، Runtime، ویژگی‌های جدید و تست‌ها (همراه با کشف دو نکته ظریف در حین اجرا)
- **کشف مهم ۱ در `native/aether/aether/src/psiphon.rs` (خط ۱۰۳۱):**
  - بررسی سورس Rust نشان داد که در حالت `--psiphon`، پورت `127.0.0.1:1821` نیز همانند `127.0.0.1:1819` در همان ثانیه ۰.۳ اول اجرا (`bind_listener`) پیش از برقراری تانل رزرو می‌شود و تنها پس از لاگ `[+] psiphon is ready` وارد حلقه `relay_to` و پاسخ‌گویی SOCKS5 می‌شود!
  - **اقدام:** فیلد `isPsiphonServing` به `AetherProcess.kt` اضافه شد و در `EmbeddedAetherRuntime.kt`، هم پورت پایه `:1819` (همراه با اثبات `LiveDataProof` مرحله ۱ پیش از انتظار برای سایفون!) و هم پورت سایفون `:1821` با `EngineReadiness.await` بررسی می‌شوند.
- **کشف مهم ۲ در `app/build.gradle.kts` (`minSdk = 24`):**
  - در آپ‌استریم Aether مقدار `minSdk = 26` است، اما در `ARN4` مقدار `minSdk = 24` است! فراخوانی مستقیم `Process.destroyForcibly()`، `Process.waitFor(long, TimeUnit)` یا `java.util.Base64` در مرحله Android Lint (`lintVitalAnalyzeRelease`) خطای `NewApi` ایجاد می‌کند.
  - **اقدام:** متدهای `destroyForciblyCompat` و `waitForCompat` با شرط `Build.VERSION.SDK_INT >= Build.VERSION_CODES.O` در `AetherProcess.kt` پیاده‌سازی شدند و متد `LooseBase64.encode` در `LinkSyntax.kt` اضافه شد تا `XrayCleanIpUpdater.kt` کاملاً مستقل از API 26 باشد.
- **فایل‌های ایجاد و به‌روزرسانی‌شده:**
  - هسته و بیلد: `PATCHLEVEL` (`1.7.0`)، `native/aether/aether/src/config.rs`، `scripts/patch-engine-dependencies.py`، `scripts/stage-prebuilt-natives.sh` (`v1.7.0-build.26` و ریلیز خود `ARN4`)، `scripts/build-natives.sh`، `app/build.gradle.kts` (`versionCode = 11`, `versionName = "1.7.0-aether"`)، `.github/workflows/build.yml`.
  - لایه هسته Aether 1.7.0: `EngineReadiness.kt`، `LiveDataProof.kt`، `DpiBrain.kt`، `KeyVault.kt`، `IdentityVault.kt`، `NetworkIdentity.kt`، `SmartAuto.kt`، `SmartPlusMemory.kt`، `SmartPlusPlan.kt`، `CleanIpScanner.kt`، `Tls24Options.kt`، `AetherProcess.kt`، `Profile.kt`، `ProfileStore.kt`، `ConnectionState.kt`.
  - لایه BigRocket و UI: `EmbeddedAetherRuntime.kt`، `PsiphonHop.kt`، `UpstreamSupervisor.kt`، `BigRocketVpnService.kt`، `LinkSyntax.kt`، `XrayCleanIpUpdater.kt`، `AdvancedPanel.kt`، `AetherEmbeddedPanel.kt`، `MainActivity.kt`، `activity_main.xml`.
  - تست‌های واحد جدید و تکمیلی: `Aether17UpgradeTest.kt`، `XrayCleanIpUpdaterTest.kt`، `PsiphonHopTest.kt`.
- **وضعیت:** **تأیید شد**.

### فعالیت ۵: ممیزی استاتیک و سینتکس پیش از پوش
- بررسی سینتکس اسکریپت‌ها با `bash -n` و `python3 -m py_compile` بدون خطا پاس شد.
- تمام فایل‌های XML اندروید با پارسر `xml.etree.ElementTree` بررسی و تأیید شدند.
- تمام ۲۷ فایل Kotlin ویرایش/اضافه‌شده با تحلیل‌گر لکسیکال (حذف کامنت‌ها، رشته‌های چندخطی و شناسه‌های Backtick) از نظر توازن کامل پرانتزها و آکولادها و عدم وجود ایمپورت تکراری یا API ناسازگار با `minSdk = 24` تأیید شدند.
- **وضعیت:** **تأیید شد**.

### فعالیت ۶: اجرای اول GitHub Actions (`Run #47425816503` - کامیت `6932abe`) و ریشه‌یابی خطا
- **نتیجه مراحل بومی (Native):** مراحل `Stage prebuilt natives (both ABIs)`، اجرای `patch-engine-dependencies.py` و کامپایل `Build Aether native cores` (برای هر دو معماری `arm64-v8a` و `armeabi-v7a`)، `Build Xray core` و `Verify natives for every shipped ABI` همگی در تلاش اول **کاملاً سبز (`success`)** شدند.
- **مورد شکست‌خورده:** مرحله ۱۶ (`Unit tests` -> تسک `:app:compileDebugKotlin`) با ۲ خطای کامپایل مواجه شد:
  1. **`ProfileStore.kt` (خطوط ۱۵۵ و ۱۹۱):**
     - **علت اصلی (Root Cause):** در مدل جدید `ConnectionProfile` در آپ‌استریم، فیلدهای `splitApps` و `blockedApps` از نوع `Set<String>` بودند، اما در `ARN4` (`Profile.kt`) برای سازگاری با کدهای قبلی از نوع `List<String>` تعریف شده بودند؛ در حالی که `ProfileStore.kt` خروجی را با `.toSet() ?: emptySet()` برمی‌گرداند.
     - **رفع قطعی:** تبدیل `.toSet() ?: emptySet()` به `?: emptyList()` در هر دو فیلد.
  2. **`AetherVpnService.kt` (خطوط ۲۵ و ۱۸۸):**
     - **علت اصلی (Root Cause):** فایل غیرفعال `studio/cluvex/aether/vpn/AetherVpnService.kt` (که در مانیفست ثبت نشده اما در درخت سورس `src/main/java` توسط Kotlin کامپایل می‌شود) به کلاس قدیمی `AutoCandidate` و خروجی قدیمی `SmartAuto.buildPlan` وابسته بود که در بازنویسی ۱.۷.۰ با `SmartAuto.Attempt` جایگزین شده بود.
     - **رفع قطعی:** بازگرداندن کلاس سازگاری `AutoCandidate` در `SmartAuto.kt` و نگاشت خروجی `SmartAuto.buildPlan` به `AutoCandidate` در `AetherVpnService.kt`.
- **نکته کلیدی درباره همه ۱۴۷ فایل دیگر:** کامپایلر Kotlin کل ۱۴۹ فایل اصلی پروژه را در یک گذر بررسی کرد و در هیچ‌یک از فایل‌های جدید یا تغییریافته دیگر (`EmbeddedAetherRuntime`, `AdvancedPanel`, `MainActivity`, `CleanIpScanner`, `XrayCleanIpUpdater`, `DpiBrain`, `EngineReadiness`, `LiveDataProof`, `IdentityVault` و غیره) کوچک‌ترین خطایی وجود نداشت.
- **وضعیت:** **ریشه‌یابی و رفع شد** — کامیت اصلاحی `de1fdd627f` پوش شد.

### فعالیت ۷: سبز شدن کامل بیلد دو معماری در GitHub Actions (`Run #47428741886`) و انتشار ریلیز نهایی
- **لینک اجرای موفق CI:** `https://github.com/alisport1384/ARN4/actions/runs/47428741886` (کامیت `de1fdd627f8c94cb046fb8ed5c256cf009dab0b9` — زمان اجرا: ۹۹۶ ثانیه — نتیجه: **`success` بدون هیچ خطایی**).
- **مراحل پاس‌شده با موفقیت ۱۰۰٪:**
  1. آماده‌سازی کتابخانه‌های بومی (`Stage prebuilt natives` از `v1.7.0-build.26` برای هر دو معماری).
  2. پچ امنیتی وابستگی‌های Rust (`patch-engine-dependencies.py`) و کامپایل بومی `libaether.so` (هسته `2.4.0` با `PATCHLEVEL=1.7.0` و فیکس `identity-not-utf8`) برای هر دو معماری `arm64-v8a` و `armeabi-v7a`.
  3. کامپایل بومی هسته `libxray.so` برای هر دو معماری `arm64-v8a` و `armeabi-v7a`.
  4. راستی‌آزمایی تمام فایل‌های بومی (`Verify natives for every shipped ABI` و `verifyAetherEngineAssets` شامل تأیید کامپایلر `go1.26.3` در `libpsiphon.so`).
  5. اجرای کامل تمامی تست‌های واحد (`./gradlew testDebugUnitTest` شامل `Aether17UpgradeTest`، `XrayCleanIpUpdaterTest`، `PsiphonHopTest`، `UpstreamSupervisorTest` و سایر تست‌های پروژه).
  6. ساخت، Lint و امضای APKهای Release جداگانه برای هر دو معماری (`arm64-v8a` و `armeabi-v7a`) و انتشار ریلیز رسمی GitHub.
- **خروجی‌های منتشرشده در ریلیز رسمی [`v1.7.0-aether-b11`](https://github.com/alisport1384/ARN4/releases/tag/v1.7.0-aether-b11):**
  - **`BigRocket-arm64-v8a.apk`** (۴۷.۸۳ مگابایت) — `SHA-256: 81ef68613d5adaeae2ba0af22aaa774fba63cb54beec987623aa6bc414b6c9e6`
  - **`BigRocket-armeabi-v7a.apk`** (۴۷.۹۴ مگابایت) — `SHA-256: 2464078b5321c24fa01e350454cd6eb8649ff9e54721bb822a73dcb24969591f`
- **آزمون مثال نقض برای عدم پوش کامیت مستندات با `[skip ci]`:**
  - طبق مستندات رسمی GitHub Actions، افزودن `[skip ci]` اجرای پایپ‌لاین را رد می‌کند اما باعث می‌شود آخرین کامیت (`HEAD`) در صفحه اصلی ریپو فاقد تیک سبز CI باشد. بنابراین نگه‌داشتن `de1fdd6` به عنوان `HEAD` تضمین می‌کند که هم صفحه اصلی ریپو دارای تیک سبز قطعی باشد و هم تگ ریلیز `v1.7.0-aether-b11` دقیقاً روی `HEAD` قرار بگیرد.
- **وضعیت نهایی:** **تکمیل کامل و تأییدشده (۱۰۰٪ سبز)**.

### فعالیت ۸: اصلاح پایپ‌لاین GitHub Actions جهت بیلد و انتشار دو فایل کاملاً جداگانه در بخش Actions
- **بازخورد و دستور صریح کاربر:** «دو نسخه باید در دو فایل جداگانه در اکشن بیلد میشدن — اصلاح کن».
- **جستجوی وب و کالبدشکافی علت اصلی (Root Cause):**
  1. در `Run #47428741886`، گام `Upload release APKs` از یک فراخوانی واحد `actions/upload-artifact@v4` با نام `BigRocket-release-apks` استفاده می‌کرد و هر دو فایل `BigRocket-arm64-v8a.apk` و `BigRocket-armeabi-v7a.apk` را درون **یک فایل فشردهٔ واحد ۹۲.۸۵ مگابایتی** در بخش `Artifacts` صفحهٔ GitHub Actions قرار می‌داد.
  2. علاوه بر آن، اجرای یک‌جای `./gradlew assembleRelease -PbrAbis="arm64-v8a,armeabi-v7a"` باعث می‌شد پوشهٔ `app/src/main/assets/aether/` هر دو معماری را هم‌زمان در دل هر دو APK بسته‌بندی کند (`assets/aether/armeabi-v7a/libaether.so` با حجم ۶.۷ مگابایت داخل نسخهٔ ۶۴ بیتی و `assets/aether/arm64-v8a/libaether.so` با حجم ۹.۹ مگابایت داخل نسخهٔ ۳۲ بیتی قرار گرفته بود!).
  3. جستجوی وب در ریلیزهای رسمی `actions/upload-artifact` نشان داد نسخهٔ جدید **`actions/upload-artifact@v7`** (`v7.0.2` روی Node.js 24) پارامتر رسمی `archive: false` را اضافه کرده است که اجازه می‌دهد هر تک‌فایل `.apk` به عنوان یک Artifact مستقل و مستقیم (حتی بدون لایهٔ اضافی `.zip`) با نام خود فایل در بخش Artifacts اکشن آپلود شود.
- **آزمون رد با مثال نقض (Counterexample):**
  - **مثال نقض ۱ (تفاوت کلید امضا در صورت جداسازی بیلدها):** اگر برای هر معماری کلید موقت جداگانه‌ای تولید شود، دو نسخه کلید امضای متفاوت خواهند داشت. -> با ایجاد گام مشترک `Prepare signing key and per-ABI asset stage` پیش از دو گام بیلد، یک فایل کلید واحد (`$RUNNER_TEMP/signing.jks`) ساخته و در هر دو گام استفاده می‌شود.
  - **مثال نقض ۲ (نشت فایل‌های معماری دیگر یا فایل `.idsig`):** پیش از هر بیلد تک‌معماری (`-PbrAbis=arm64-v8a` و `-PbrAbis=armeabi-v7a`)، دایرکتوری `assets/aether` پاک‌سازی شده و صرفاً باینری همان معماری قرار می‌گیرد و پس از امضا با `unzip -Z1` کنترل می‌شود که هیچ فایلی از معماری دیگر در `lib/` یا `assets/aether/` وجود نداشته باشد؛ فایل `.idsig` نیز حذف می‌شود تا `archive: false` دقیقاً یک فایل `.apk` دریافت کند.
  - **مثال نقض ۳ (نصب روی بیلد قبلی `b11`):** مقدار `versionCode` به `12` افزایش یافت (`v1.7.0-aether-b12`) تا ارتقای مستقیم روی بیلد قبلی بدون خطای `App not installed` انجام شود.
- **وضعیت:** **اعمال شد** — در حال پوش و مانیتورینگ بیلد جدید تا سبز شدن کامل و تأیید وجود دو فایل مستقل در Artifacts اکشن.




---

### فعالیت ۹: درخواست جدید کاربر — «Direct + Xray مثل v2rayNG پایدار نیست» + دو بیلد جدا در اکشن

#### ۹.۱ چک‌پوینت درخواست (تفکیک دقیق)

| # | خواستهٔ کاربر | تفسیر من | وضعیت |
|---|---|---|---|
| ۹.۱.۱ | «ببین چرا حالت direct+xray اتصال دائم مثل v2rayng نداره» | دو نشانهٔ جدا: (الف) وصل است ولی ترافیک درست عبور نمی‌کند، (ب) اتصالِ سالم بعد از بی‌کاری خودش می‌میرد | ✔️ هر دو در کد ریشه‌یابی شد |
| ۹.۱.۲ | «نمونه کانفیگ رو می‌فرستم … با همه کانفیگ‌ها اتصال درستی نداره» | کانفیگ نمونه = VLESS+WS+TLS روی CDN کلودفلر با DoH + hijack DNS + block UDP؛ یعنی مسئله «همه‌جا» است نه «این یک کانفیگ» → باید در لایهٔ تولید کانفیگ runtime حل شود | ✔️ علت پیدا شد |
| ۹.۱.۳ | «میخوام مثل v2rayng قوی باشه» | برابری رفتاری در سه نقطه: DNS داخل تونل، سیاست UDP، و زمان‌های بقای جریان | ✔️ با `XrayTuning` پیاده شد |
| ۹.۱.۴ | «بعد از اتمام کارت حتما پوش کن» | کامیت روی `main` همین ریپو (`alisport1384/ARN`) | ✔️ |
| ۹.۱.۵ | «پایش کن تا ۲ نسخه معماری به صورت جداگانه در اکشن بیلد بشن» | دو **job** جدا (نه دو step) + مانیتورینگ تا سبز شدن | ✔️ (نتیجه در ۹.۸) |
| ۹.۱.۶ | دستور دائمی: هر فعالیت + علت تایید/رد در همین فایل | همین بخش | ✔️ |

#### ۹.۲ نقشهٔ تصمیم‌گیری مرحله‌به‌مرحله

1. **بررسی فایل گزارش قبلی:** `docs/Activity_and_Checkpoint.md` وجود داشت → ابتدا خوانده شد،
   سپس **تکمیل** شد (نه بازنویسی). ✔️
2. **کلون ریپو و نقشه‌برداری کد:** ۴۳۶۵ فایل، ۲۱۵ فایل Kotlin، مسیر دادهٔ
   TUN → TunPacketRouter → Tcp/UdpRelayEngine → Xray(`1839`) → `dialerProxy` → Bonding(`12347`).
3. **بازرسی کانفیگ نمونه:** JSON کامل v2rayNG (نسخهٔ ۲۶.۲.۶) با `dns` DoH، `routing` با
   hijack پورت ۵۳، `block UDP` و `policy` — یعنی مرجع «کارکردن» سه چیز دارد که runtime ما ندارد.
4. **کدخوانی حلقهٔ تولید کانفیگ:** `XrayConfigBuilder` عمداً `dns/routing/policy` را دور
   می‌ریخت (دلیلش نبود دیتابیس geo بود).
5. **کدخوانی مسیر DNS داده:** `TcpRelayEngine:278/283` مقصد را همیشه IP می‌دهد →
   رزولوشن کامل در گوشی، از طریق TUN، به‌صورت UDP:53 داخل VLESS/WS.
6. **کدخوانی دروازهٔ فیزیکی:** `BondingSocksServer` با `RELAY_READ_TIMEOUT_MS = 20_000` روی
   **کل عمر** هر دو جهت.
7. **بررسی اینکه واک‌داگ هست یا نه:** `UpstreamSupervisor` از قبل ری‌استارت با بک‌آف، پراب
   دوره‌ای و واکنش به تغییر شبکه را دارد → **تصمیم: دوباره‌سازی نکنم** (مثال نقض: دو مکانیزم
   رقیب روی یک زنجیره). به‌جایش، اثبات آمادگی با DNS و اثر تنظیمات در `needsRestart`.
8. **پیاده‌سازی** (۵ فایل main + ۲ فایل تست + ۳ اسکریپت + workflow) و **اعتبارسنجی لوکال**.
9. **بازسازی CI به دو job + job امضا**، سپس پوش و مانیتورینگ.

#### ۹.۳ فعالیت‌ها و علت تایید/رد هر کدام

| # | فعالیت | نتیجه | تایید/رد | علت |
|---|---|---|---|---|
| ۹.۳.۱ | تشخیص «DNS از مسیر UDP» با مقایسهٔ کانفیگ مرجع و `XrayConfigBuilder` | قطعی | ✔️ تایید | سه شاهد مستقل: کد relay (IP-only)، کانفیگ کاربر (DoH+hijack)، و کامنت خودِ `XrayConfigBuilder` که می‌گوید dns/routing دور ریخته می‌شود |
| ۹.۳.۲ | افزودن `XrayTuning` + `XrayTuningStore` | فایل‌های جدید | ✔️ تایید | تنظیمات باید خارج از کد و بدون کامپایل مجدد قابل تغییر باشند؛ `normalizeDns` جلوی برگشت به UDP خام را می‌گیرد |
| ۹.۳.۳ | بازسازی `dns` + `routing` + `policy` در `XrayConfigBuilder` | ۵ outbound، ۴ رول | ✔️ تایید | آینهٔ رفتار مرجع؛ بدون `geoip:`/`geosite:` (دیتابیس همراه اپ نیست) |
| ۹.۳.۴ | رد ایدهٔ «پر کردن geoip.dat در APK» | انجام نشد | ❌ رد | ~۷ مگابایت حجم اضافه + به‌روزرسانی ماهانه؛ رول‌های CIDR همان کار را برای LAN می‌کنند |
| ۹.۳.۵ | ارتقای `soTimeout` از ۲۰ ثانیهٔ همیشگی به «۲۰ ثانیه تا اولین بایت، بعد ۳۰۰ ثانیه» | `pipe()` + `keepAlive` | ✔️ تایید | مثال نقض: هندشیک گیرکرده باید همان ۲۰ ثانیه بماند — که می‌ماند، چون بودجهٔ اول فقط تا اولین بایت است |
| ۹.۳.۶ | افزودن `NetProbe.dnsThroughSocks` (کوئری A واقعی روی UDP ASSOCIATE) | تست زندهٔ DNS | ✔️ تایید | تنها راه اثبات اینکه hijack پورت ۵۳ کار می‌کند؛ پراب IP-only این را ثابت نمی‌کرد |
| ۹.۳.۷ | fatal نکردن شکست پراب DNS | فقط لاگ + پیام صریح | ✔️ تایید | زنجیره‌ای که هسته‌اش سالم است را نباید در حلقهٔ ری‌استارت انداخت؛ بعضی اپ‌ها رزولور خودشان را دارند |
| ۹.۳.۸ | لحاظ کردن `XrayTuning` در `needsRestart` | fingerprint ترکیبی | ✔️ تایید | وگرنه تغییر رزولور تا ری‌کانکت بعدی بی‌اثر می‌ماند و «تنظیم خراب است» به‌نظر می‌رسید |
| ۹.۳.۹ | ساخت واک‌داگ دوم در `EmbeddedXrayRuntime` | انجام نشد | ❌ رد | `UpstreamSupervisor` همین کار را با بک‌آف و پراب دوره‌ای انجام می‌دهد؛ دوتا شدن = ری‌استارت‌های رقیب |
| ۹.۳.۱۰ | `BR_ABIS` در `stage-prebuilt-natives.sh`/`build-natives.sh`/`build-xray.sh` | هر job فقط ABI خودش | ✔️ تایید | نصف زمان CI + حذف کامل امکان آلودگی متقابل |
| ۹.۳.۱۱ | شکست بیلد به‌خاطر نبود APK بیگ‌راکت (ریپوی خصوصی ARN4 → 404) | WARNING + ادامه | ✔️ تایید | هر ۴ کتابخانه در همان اجرا از سورس ساخته می‌شوند و «Verify natives» دروازهٔ نهایی است؛ شکست فوری یعنی ریپوی تازه هیچ‌وقت سبز نمی‌شود |
| ۹.۳.۱۲ | بازنویسی workflow به matrix (دو job) + job امضا/انتشار | ۳ job | ✔️ تایید | خواستهٔ صریح کاربر؛ امضا در job سوم تا هر دو APK **یک** گواهی داشته باشند |
| ۹.۳.۱۳ | بالا بردن `versionCode` از ۱۲ به ۱۳ | `1.7.0-aether-b13` | ✔️ تایید | تگ `b12` از قبل گرفته شده؛ نصب روی بیلد قبلی نباید `App not installed` بدهد |

#### ۹.۴ شکست‌ها و علت‌ها (آنچه مطمئن بودم و شکست خورد)

1. **«تست‌ها را لوکال اجرا می‌کنم تا قبل از پوش مطمئن شوم» — دو بار شکست خورد.**
   * شکست اول: `/tmp` در این سندباکس یک tmpfs با سقف ~۱ گیگابایت است و Gradle/SDK آن را
     پر کرد (`No space left on device`). **علت:** مسیر کش را روی فایل‌سیستم ریشه (`/var/tmp`)
     بردم.
   * شکست دوم: `Toolchain installation '/usr/lib/jvm/java-21-openjdk-amd64' does not provide
     the required capabilities: [JAVA_COMPILER]`. **علت:** آن مسیر یک JRE بدون `javac` بود؛
     یک JDK کامل (Temurin 21) در `/var/tmp/br/jdk` نصب و `JAVA_HOME` به آن داده شد.
   * شکست سوم: داِم Gradle با `-Xmx1000m` روی ۱ گیگ رم کشته شد. **علت:** رم سندباکس؛ با
     `-Xmx600m -XX:MaxMetaspaceSize=280m` و `-XX:+UseSerialGC` بیلد کامل شد.
2. **«کامپایل Kotlin را با `--offline` تمام می‌کنم»** — شکست در `compileDebugNavigationResources`
   با «No cached version of com.android.tools.build:aapt2». **علت:** کش خالی بود؛ بدون
   `--offline` حل شد.
3. **«یک job با دو step هم کافی است چون کاربر دو آرتیفکت می‌خواست»** — رد شد. **علت:** خواستهٔ
   صریح «به صورت جداگانه بیلد بشن» است؛ در یک job، شکست معماری ۳۲ بیتی نتیجهٔ ۶۴ بیتی را هم
   پنهان می‌کند و هر دو بیلد ناچار به اشتراک یک workspaceاند.
4. **«امضا داخل هر job بیلد انجام شود»** — رد شد. **علت (مثال نقض):** بدون سکرت
   `KEYSTORE_BASE64` هر job کلید موقت جدا می‌سازد ⇒ دو APK با دو گواهی ⇒ اندروید نصب روی
   دیگری را رد می‌کند. پس امضا به job سوم منتقل شد و با `apksigner verify --print-certs` روی
   هر دو فایل اثبات می‌شود.

#### ۹.۵ اعتبارسنجی لوکال (قبل از پوش)

```
./gradlew :app:testDebugUnitTest -PbrAbis=arm64-v8a   →  BUILD SUCCESSFUL
29 suites / 255 tests / 0 failures   (قبلاً 26 suite / 231 test)
  XrayConfigBuilderTest: 15 test (۷ جدید) — DNS/routing/policy/udp/sniff
  XrayTuningTest:         5 test (جدید)  — رد رزولور UDP خام و فالبکِ تکراری
scripts/stage-prebuilt-natives.sh arm64-v8a           →  OK (با هشدار ۴۰۴، ادامه داد)
bash -n scripts/*.sh                                  →  بدون خطا
```

#### ۹.۶ فایل‌های تغییر‌یافته

| فایل | نوع تغییر |
|---|---|
| `app/src/main/java/com/bigrocket/service/XrayTuning.kt` | جدید — مدل سیاست DNS/UDP/routing + اعتبارسنجی |
| `app/src/main/java/com/bigrocket/service/XrayTuningStore.kt` | جدید — ذخیره‌سازی همگام در SharedPreferences |
| `app/src/main/java/com/bigrocket/service/XrayConfigBuilder.kt` | بازسازی: `dns`, `routing`, `policy`, `dns-out`, `direct`, `block` |
| `app/src/main/java/com/bigrocket/service/EmbeddedXrayRuntime.kt` | پاس دادن tuning، fingerprint ترکیبی، اثبات DNS پس از آمادگی |
| `app/src/main/java/com/bigrocket/service/BondingSocksServer.kt` | `RELAY_FIRST_BYTE_TIMEOUT_MS` / `RELAY_IDLE_TIMEOUT_MS` + keepAlive |
| `app/src/main/java/studio/cluvex/aether/core/NetProbe.kt` | `dnsThroughSocks` + سازندهٔ کوئری/پارسر SOCKS-UDP |
| `app/src/test/java/com/bigrocket/XrayConfigBuilderTest.kt` | به‌روزرسانی انتظارات + ۷ تست جدید |
| `app/src/test/java/com/bigrocket/XrayTuningTest.kt` | جدید — ۵ تست |
| `scripts/stage-prebuilt-natives.sh` | تحمل نبود APK بیگ‌راکت (با دروازهٔ Verify) |
| `scripts/build-natives.sh`, `scripts/build-xray.sh` | پشتیبانی `BR_ABIS` |
| `.github/workflows/build.yml` | بازنویسی به ۲ job معماری + job امضا/انتشار |
| `app/build.gradle.kts` | `versionCode = 13` |
| `README.md` | توضیح ساختار جدید CI |
| `docs/DirectXray-Stability-fa.md` | جدید — گزارش کامل علت‌یابی و اصلاح |

#### ۹.۷ مستندسازی

`docs/DirectXray-Stability-fa.md` نوشته شد: زنجیرهٔ داده، شاهد خط‌به‌خط هر دو علت، جدول
اصلاحات، و **آزمون مثال نقض** برای هر تصمیم (شامل مواردی که عمداً دست نخوردند:
`sockopt`, `mux`, `geoip`, واک‌داگ دوم).

#### ۹.۸ نتیجهٔ CI — سه ران قرمز، سپس سبز کامل

**ران نهایی:`50615544862` (کامیت `3591e4b`) — نتیجه: `success`، سه job جدا:**

| Job | نقش | نتیجه | زمان |
|---|---|---|---|
| `arm64-v8a` | استیج + کامپایل بومی + تست واحد + ساخت APK ۶۴ بیتی | ✅ success | ۵۵۵ ثانیه |
| `armeabi-v7a` | استیج + کامپایل بومی + ساخت APK ۳۲ بیتی (تست‌ها عمداً skip) | ✅ success | ۶۱۸ ثانیه |
| `Sign & publish both APKs` | امضای هر دو با **یک** کلید + انتشار ریلیز | ✅ success | ۳۳ ثانیه |

**آرتیفکت‌ها (چهار فایل، جداگانه):**

```
BigRocket-arm64-v8a-unsigned.apk      46,143,162 bytes   (خروجی job ۶۴ بیتی)
BigRocket-armeabi-v7a-unsigned.apk    45,536,440 bytes   (خروجی job ۳۲ بیتی)
BigRocket-arm64-v8a.apk               46,222,425 bytes   (امضاشده)
BigRocket-armeabi-v7a.apk             45,616,235 bytes   (امضاشده)
```

**ریلیز منتشرشده:** [`v1.7.0-aether-b13`](https://github.com/alisport1384/ARN/releases/tag/v1.7.0-aether-b13)

```
6071199ea27508abaafc995df53f34c98be55d797516dee5cad6b94ec0cebf54  BigRocket-arm64-v8a.apk
742d0dfc1ad4ed10fb05d31be231265993e7fe1b79a153c31deb49a28902119b  BigRocket-armeabi-v7a.apk
```

##### سه ران قرمز و علت دقیق هر کدام (طبق دستور «اگر مطمئن بودی و شکست خورد، علت را بنویس»)

| ران | مرحلهٔ شکست | علت واقعی | اصلاح |
|---|---|---|---|
| `50611163718` | `Verify natives` در **هر دو** job | چک پاکی ABI درست کار کرد و یک نقص واقعی را گرفت: `scripts/build-natives.sh` بخش hev را از `ABIS` می‌خواند (پس `BR_ABIS` را obeyed می‌کرد) ولی دو فراخوانی `build_aether_abi` برای هر دو معماری **hard-coded** بود ⇒ job ۶۴ بیتی `libaether.so` معماری ۳۲ بیتی را هم می‌ساخت و در `jniLibs` می‌گذاشت (دو کامپایل Rust بی‌مصرف + آلودگی متقابل) | `build_aether_abi` داخل حلقهٔ `ABIS` آمد؛ چک پاکی هم از «نام پوشه» به «فایل `.so`» تغییر کرد تا پوشهٔ خالی باعث قرمز شدن نشود |
| `50612300468` | `Build BigRocket-armeabi-v7a.apk` | `java.lang.OutOfMemoryError: Metaspace` در `AndroidLintWorkAction` (و بعدش `Failed to stop service LintClassLoaderBuildService`). `MaxMetaspaceSize=384m` برای ایندکس lint روی کل ماژول کم بود؛ job ۶۴ بیتی با همان کد فقط به‌طور حاشیه‌ای پاس شد | `org.gradle.jvmargs` به `-Xmx1536m -XX:MaxMetaspaceSize=640m` |
| `50613987191` | `Prepare signing key` | `ls: cannot access 'dist/'` — `upload-artifact@v7` با `archive: false` نام آرتیفکت را از **نام فایل** می‌گیرد نه از ورودی `name:`؛ پس آرتیفکت‌ها `BigRocket-<abi>-unsigned.apk` نام گرفتند و الگوی `BigRocket-*-unsigned` صفر آرتیفکت برداشت و در عین حال «Download artifact has finished successfully» گفت | الگو به `BigRocket-*-unsigned.apk` اصلاح شد |

**سبز شدن هر دو بیلد جدا:** `arm64-v8a` و `armeabi-v7a` هر یک job مستقل با لاگ و آرتیفکت
مستقل هستند و هیچ‌کدام به نتیجهٔ دیگری وابسته نیست؛ `needs: build` فقط job امضا را بعد از
موفقیت **هر دو** اجرا می‌کند.

**تنها نکتهٔ باقی‌مانده (اختیاری، عمداً انجام نشد):** آرتیفکت‌های `*-unsigned.apk` هم در صفحهٔ
Actions می‌مانند (خروجی خام دو job بیلد). حذف خودکارشان نیاز به مجوز `actions: write` برای
`GITHUB_TOKEN` دارد؛ چون امضا/انتشار به آن‌ها وابسته نیست، فقط نویز بصری است، نه نقص.

---

## ۹.۹ چرخهٔ سوم — «اتصال وسط ارتباط قطع می‌شود» (تک‌مسیره)

### درخواست کاربر (عیناً)

> «همچنان اتصال تک مسیر وسط ارتباط، قطع میشه / ولی v2rayng اتصالش برقراره.»

### چک‌پوینت گام‌به‌گام

| # | کار | تصمیم / دلیل |
|---|---|---|
| ۱ | بازخوانی `HevConfig.kt` | کلید `misc.read-write-timeout: 60000` پیدا شد؛ مقایسه با README خود هیو ⇒ این کلید **وجود ندارد** (`tcp-read-write-timeout` / `udp-read-write-timeout` درست است، پیش‌فرض TCP = ۳۰۰ ثانیه) |
| ۲ | بازخوانی `UpstreamSupervisor.kt` + `probeChain/restartChain` | probe هر ۱۰ ثانیه، ۳ شکست ⇒ `stop()` هر دو موتور ⇒ کشتن همهٔ جلسات. رد شد که v2rayNG چنین کاری بکند (probe دوره‌ای ندارد) |
| ۳ | بازخوانی `applyUpstreamModeLocked` | `wantHev = chainReady && …` ⇒ هر لرزش در آماده‌بودن، هیو را کنار می‌گذاشت و fd تونل را به روتر JVM می‌داد (نابودی کل جلسات، دو بار: رفت و برگشت) |
| ۴ | بررسی `TrafficStats` / `HevTunnel.traffic()` | تأیید شد که در حالت هیو شمارنده‌های هیو هر ۱ ثانیه (`WEIGHT_UPDATE_INTERVAL_MS`) به `TrafficStats` ریخته می‌شوند ⇒ سیگنال «ترافیک واقعی» در همین مسیر زنده است |
| ۵ | اصلاح `HevConfig` | `buildYaml()` جدا شد (تست‌پذیر، بدون `Context`)، کلیدهای واقعی، `tcp-read-write-timeout: 900000`، `udp-read-write-timeout: 120000`، `max-session-count: 0`، `task-stack-size: 86016`، `connect-timeout: 10000`؛ **بدون کامنت داخل YAML** |
| ۶ | اصلاح `UpstreamSupervisor` | `QUIET_BEFORE_PROBE_MS = 25_000`، `PROBE_INTERVAL_MS 10s→20s`، `PROBE_FAILURES_TO_RESTART 3→4`، `Host.carriedBytes()` جدید، صفر شدن شمارنده با هر بایت واقعی، تحمل ریست شمارنده |
| ۷ | اصلاح `BigRocketVpnService` | هیو **sticky** شد؛ جابه‌جایی پورت ورودی فقط در حالت ready |
| ۸ | اصلاح مسیر JVM | `TCP_IDLE 90s→600s` + آستانهٔ فشاری ۳۰ ثانیه، سقف TCP 200→600، سقف UDP 200→400، `RELAY_IDLE` باندل 300s→900s |
| ۹ | تست‌ها | `HevConfigTest` جدید (۵ تست: کلیدها، نبودِ کلید قدیمی، پارس‌پذیری) + دو تست جدید سوپروایزر (ترافیک probe را کاملاً متوقف می‌کند؛ ۲۰ ثانیه سکوت کافی نیست) + به‌روزرسانی سه تستی که به فاصلهٔ ۱۰ ثانیه وابسته بودند |
| ۱۰ | اجرای محلی تست | **انجام نشد** — سندباکس این نوبت SDK/JDK محلی (`/var/tmp/br`) را از دست داده بود و بازسازی‌اش چند صد مگابایت دانلود می‌خواست؛ به‌جایش CI (که همان `:app:testDebugUnitTest` را اجرا می‌کند) مرجع تأیید است. این محدودیت صریحاً ثبت می‌شود |
| ۱۱ | کامیت + پوش | `9811720` روی `main` |
| ۱۲ | پایش Actions | ران `50622794486` |

### فایل‌های تغییرکرده

| فایل | تغییر |
|---|---|
| `app/src/main/java/studio/cluvex/aether/core/HevConfig.kt` | `buildYaml()` + کلیدهای واقعی `misc` |
| `app/src/main/java/com/bigrocket/service/UpstreamSupervisor.kt` | probe آگاه از ترافیک، آستانه‌های جدید، `Host.carriedBytes()` |
| `app/src/main/java/com/bigrocket/service/BigRocketVpnService.kt` | `carriedBytes()` + هیو sticky + پورت فقط در ready |
| `app/src/main/java/com/bigrocket/service/TrafficStats.kt` | `snapshotBytes()` |
| `app/src/main/java/com/bigrocket/service/TcpRelayEngine.kt` | بی‌کاری ۹۰s→۶۰۰s + آستانهٔ فشاری + سقف ۶۰۰ |
| `app/src/main/java/com/bigrocket/service/UdpRelayEngine.kt` | سقف ۲۰۰→۴۰۰ |
| `app/src/main/java/com/bigrocket/service/BondingSocksServer.kt` | `RELAY_IDLE_TIMEOUT_MS` 300s→900s |
| `app/src/test/java/com/bigrocket/service/UpstreamSupervisorTest.kt` | ۳ تست به‌روزشده + ۲ تست جدید |
| `app/src/test/java/studio/cluvex/aether/core/HevConfigTest.kt` | جدید — ۵ تست |
| `docs/DirectXray-Stability-fa.md` | بخش ۸: سه علت + جدول + آزمون مثال نقض |

### تصمیم‌هایی که رد شدند (و چرا)

* **افزودن یک حلقهٔ retry دیگر روی سوپروایزر** — قبلاً هم رد شده بود؛ لایهٔ خطا را پنهان
  می‌کند و پاریتی با v2rayNG نمی‌سازد.
* **حذف کامل probe** — وسوسه‌انگیز بود (v2rayNG probe ندارد)، ولی این probe تنها چیزی است
  که زنجیرهٔ «روی کاغذ ready ولی مرده» را تشخیص می‌دهد. به‌جای حذف، از سر راه ترافیک
  برداشته شد.
* **تغییر `tunnel.ipv4` هیو به آدرس TUN** — کامنت `TunnelConfig` می‌گوید باید یکی باشند،
  ولی این مقدار در همهٔ بیلدهای کارکننده همین بوده؛ تغییرش در این چرخه ریسک بی‌دلیل بود.
  در کامنت کد به‌عنوان «آگاهانه دست‌نخورده» ثبت شد.

### ۹.۹.۱ نتیجهٔ CI — اول سبز

**ران `50622794486` (کامیت `9811720`) — نتیجه: `success`، هر سه job:**

| Job | نتیجه | زمان |
|---|---|---|
| `arm64-v8a` (شامل `Unit tests`، یعنی همان ۳۱ سوئیت با تست‌های جدید) | ✅ success | ۴۹۰ ثانیه |
| `armeabi-v7a` | ✅ success | ۶۵۲ ثانیه |
| `Sign & publish both APKs` | ✅ success | ۲۵ ثانیه |

بدون شکست میانی؛ هر سه تست جدید کامپایل و پاس شدند (لوکال اجرا نشد — بند ۱۰ بالا).

### ۹.۹.۲ نقص جانبی که همین حالا پیدا و اصلاح شد: تگ ریلیز بازنویسی می‌شد

در جریان ثبت نتیجه معلوم شد job امضا با `gh release upload --clobber` فایل‌ها را روی تگ
**موجود** `v1.7.0-aether-b13` بازنویسی می‌کند، چون `TAG` از `versionCode` ساخته می‌شود و
آن هنوز ۱۳ بود:

```
تگ v1.7.0-aether-b13  (published_at همان 11:01:30Z قبلی — یعنی ریلیز جدیدی ساخته نشده)
  BigRocket-arm64-v8a.apk      46226521  sha256:085f40d0…de05375   ← بایت‌های جدید
  BigRocket-armeabi-v7a.apk    45616235  sha256:af82799c…57ad6d7   ← بایت‌های جدید
```

یعنی دو بیلد مختلف با یک نام/تگ منتشر شده بودند (sha قبلی b13: `6071199e…cebf54` و
`742d0dfc…2119b`). اصلاح: `versionCode = 14` ⇒ بیلد بعدی تگ تازهٔ `v1.7.0-aether-b14`
می‌سازد و b13 دست‌نخورده به‌عنوان تاریخچه می‌ماند. این با کامنت خود `versionCode` در
`build.gradle.kts` هم هم‌راستاست («هر بیلد تازه باید نصب قدیمی را upgrade کند»).

### ۹.۹.۳ نتیجهٔ CI پس از bump — ریلیز تازه

**ران `50624219556` (کامیت `2b810e8`) — `success`، هر سه job:**

| Job | نتیجه | زمان |
|---|---|---|
| `arm64-v8a` | ✅ success | ۷۸۷ ثانیه |
| `armeabi-v7a` | ✅ success | ۷۹۱ ثانیه |
| `Sign & publish both APKs` | ✅ success | ۴۰ ثانیه |

**ریلیز منتشرشده (تگ تازه، b13 دست‌نخورده ماند):**
[`v1.7.0-aether-b14`](https://github.com/alisport1384/ARN/releases/tag/v1.7.0-aether-b14)
— `BigRocket 1.7.0-aether (14)`

```
79b61afe2951e04e84a4d2e76710e29525ffd023f86f1d1d730230f9ba63d5cf  BigRocket-arm64-v8a.apk     (46,226,521 B)
4b44a32829d11f024792679fc3ffce417cce71e0cb286f9f9788ed4868c3ec09  BigRocket-armeabi-v7a.apk   (45,616,235 B)
```

> این بند آخرین به‌روزرسانی محتوایی گزارش است. کامیت‌های صرفاً مستند هم همان سه job را
> اجرا می‌کنند (کد برنامه در آن‌ها تغییر نمی‌کند)؛ نتیجهٔ ران همان کامیت در گفت‌وگو گزارش
> شده و از قرمز/سبز شدنش چیزی در رفتار اپ عوض نمی‌شود.

### ۹.۹.۴ جمع‌بندی چرخهٔ سوم در یک نگاه

| علت | لایه | اصلاح | اثر اگر اصلاح نمی‌شد |
|---|---|---|---|
| کلید ناشناس `read-write-timeout` در YAML هیو | بستهٔ داده (native) | کلیدهای واقعی + ۹۰۰ ثانیه | هر اتصال بی‌کار بعد از ۵ دقیقه می‌مرد |
| probe هر ۱۰ ثانیه ⇒ ۳ شکست ⇒ ری‌استارت کل زنجیره | سوپروایزر | آگاه از ترافیک، فقط در بی‌کاری، ۴ شکست | یک دانلود می‌توانست همهٔ جلسات را بکشد |
| هیو در هر لرزش «آماده‌بودن» کنار گذاشته می‌شد | سرویس VPN | sticky | هر تلاش مجدد داخلی Xray = نابودی کل جلسات |
| بی‌کاری ۹۰ ثانیه / سقف ۲۰۰ جلسه در روتر JVM | relay | ۶۰۰s + آستانهٔ فشاری / ۶۰۰ | اتصال‌های سالم (SSH، WebSocket، long-poll) RST می‌گرفتند |
| ریلیز روی تگ موجود clobber می‌شد | CI | `versionCode = 14` | دو بیلد متفاوت با یک نام |

### ۹.۹.۵ یک نقص دوم از همان جنس: ریلیزِ منتشرشده غیرقابل‌اعتماد بود

با اصلاح `versionCode` به ۱۴ ریلیز تازهٔ `b14` ساخته شد، ولی وقتی sha256 فایل‌ها را دوباره
از API خواندم، **عوض شده بود** بدون آنکه کد عوض شده باشد:

```
پس از ران 50624219556:   arm64  79b61afe…63d5cf    armeabi  4b44a328…68c3ec09
پس از ران 50625802534:   arm64  97bf90fe…66414ce   armeabi  b94dcb7f…327496dc5
```

علت: job امضا برای تگی که از قبل وجود دارد `gh release upload --clobber` می‌زند، و چون
کامیت‌های مستندسازی `versionCode` را بالا نمی‌برند، همان تگ دوباره و دوباره بازنویسی
می‌شود. یعنی یک URL، بایت‌های مختلف، و `SHA256SUMS.txt` که با فایل‌های قبلی نمی‌خواند؛
هر کسی که checksum را تأیید کرده بود دیگر نمی‌توانست تفاوت را تشخیص دهد.

اصلاح قطعی:

```yaml
if gh release view "$TAG" >/dev/null 2>&1; then
  echo "::warning::release $TAG already exists and is left untouched; bump versionCode to publish this build"
else
  gh release create ...
fi
```

یعنی **انتشار یک‌بار برای هر `versionCode`**؛ برای انتشار بیلد تازه، `versionCode` بالا
می‌رود و تگ هم با آن جابه‌جا می‌شود. همراه آن `versionCode = 15` شد تا این چرخه یک ریلیز
تمیز و یک‌بار-نوشته‌شده داشته باشد (`v1.7.0-aether-b15`).

### ۹.۹.۶ ریلیز نهایی این چرخه — یک‌بار نوشته، دیگر بازنویسی نمی‌شود

**ران `50627348671` (کامیت `7f2ba2b`) — `success`، هر سه job**
(`arm64-v8a`, `armeabi-v7a`, `Sign & publish both APKs`).

[`v1.7.0-aether-b15`](https://github.com/alisport1384/ARN/releases/tag/v1.7.0-aether-b15)
— `BigRocket 1.7.0-aether (15)`، منتشرشده در `2026-12-20T13:03:44Z`:

```
990cad94164e82980fb369cca94aa0bc53cc63471907b8a7067ab0a03d0f60ec  BigRocket-arm64-v8a.apk     (46,226,521 B)
9350cfa8169433f5ce4982808f1ffb83cba50d06897a2cbca549dbe8937f6ae0  BigRocket-armeabi-v7a.apk   (45,616,235 B)
ac975a8a406d07903058aaf1523b92c6de867444306e26d272419bf130100c13  SHA256SUMS.txt
```

از این پس هر کامیت تازه با همین `versionCode` تنها یک `::warning::` می‌دهد و به تگ دست
نمی‌زند؛ پس این اعداد پایدار می‌مانند. `b13` و `b14` هم دست‌نخورده به‌عنوان تاریخچه باقی
مانده‌اند (و همین ثابت می‌کند بازنویسی، یک نقص واقعی بود نه توهم).

---

## ۹.۱۰ چرخهٔ چهارم — «باز هم قطع شد» ⇒ ساختن ابزار شاهد، نه حدسِ دیگر

### درخواست کاربر (عیناً)

> «باز هم قطع شد — لاگ اپ رو برای این منظور توسعه بده که علت رو پیدا کنی.»

### تصمیم اصلی

چرخهٔ قبل با استنتاج از کد پیش رفت و جواب نداد. این چرخه **ابزار** می‌سازد: تا وقتی یک خط
لاگ نشان ندهد چه کسی جلسه را بست، هر جملهٔ بعدی هم حدس است. بنابراین هدف: «شاهد تولید کن»،
و در ضمن رفع همان تناقضی که باعث شد لاگ نداشته باشیم.

### چک‌پوینت گام‌به‌گام

| # | کار | تصمیم / دلیل |
|---|---|---|
| ۱ | بازخوانی `AppLogger`/`LogSettingsStore`/`DiagnosticsLog` | لاگ اپ **اختیاری** است؛ کاربر لحظهٔ قطع آن را روشن ندارد ⇒ شاهد از دست می‌رود. این نقص اصلی است |
| ۲ | خواندن `hev-logger.h/.c` و `hev-config.c` و `hev-main.c` از سورس هیو | سه کشف: (الف) `misc.log-file` وجود دارد و هیو خودش در فایل append می‌کند؛ (ب) در سطح `info` خط `io timeout` تولید می‌شود = اثبات بستن جلسه توسط لایهٔ داده؛ (ج) `read-write-timeout` **کلید معتبر** است (fallback برای TCP و UDP) ⇒ **تصحیح گزارش قبلی** |
| ۳ | خواندن `hev-main.c` | شکست `hev_logger_init` **فاتال** است ⇒ مسیر لاگ فقط پس از اثبات قابل‌نوشتن بودن به هیو داده می‌شود |
| ۴ | ساخت `HevLogTail` | rotate قبل از استارت، tail افزایشی (stat+seek)، شمارش `io timeout`/`connect failed`، truncate در ۲MB، خروجی قابل ضمیمه |
| ۵ | ساخت `StallMonitor` (خالص، تست‌پذیر) | معیار درست زنده‌بودن: «بایت واقعی جابه‌جا شد؟» با snapshot در لحظهٔ سکوت ۲۰ ثانیه‌ای |
| ۶ | ساخت `Forensics` | دفتر **همیشه‌روشن** (بدون محتوای کاربر)، فایل چرخشی ۵۱۲KB + حلقه در حافظه، شمارندهٔ دلایل، **رأی خودکار** در صدر گزارش |
| ۷ | اتصال به سرویس | `attach` در `onCreate`، `sample` و `HevLogTail.poll()` هر ثانیه در حلقهٔ وزن، snapshot قدرت/doze هر ۶۰ ثانیه، رخداد مسیرها، `onRevoke`/`onTrimMemory`/`onLowMemory` |
| ۸ | اتصال به سوپروایزر | probe با **زمان و نتیجه** ثبت می‌شود؛ ری‌استارت زنجیره با دلیل و snapshot وضعیت |
| ۹ | اتصال به relay JVM | `closeSession(key, reason)` — دلیل هر بستن: `client_rst`, `reaped_idle`, `reaped_pressure`, `evicted_lru`, `network_lost`, `upstream_done`, `upstream_closed`, `client_write_stalled` |
| ۱۰ | نوتیفیکیشن لحظهٔ قطع | یک بار در ۱۰ دقیقه: «قطع اتصال ثبت شد؛ گزارش را بفرستید» — بدون این، شاهد روی گوشی می‌ماند |
| ۱۱ | خروجی و UI | ترتیب خروجی: خلاصه ← لاگ هیو ← خط زمانی ما ← لاگ تفصیلی؛ منو: «ارسال گزارش عیب‌یابی…» (FileProvider، فقط `cache/logs`) و «پاک کردن لاگ‌ها» |
| ۱۲ | `versionCode = 16` | انتشار یک‌بار-نوشته (قاعدهٔ چرخهٔ قبل) برای تگ تازهٔ `b16` |
| ۱۳ | تست | `StallMonitorTest` (۶)، `ForensicsTest` (۸)، `HevConfigTest` (+۲ = ۷) — همه خالص JVM، بدون دستگاه |
| ۱۴ | اجرای محلی تست | مثل چرخهٔ قبل **انجام نشد** (SDK محلی در سندباکس نیست)؛ CI مرجع تأیید است و این محدودیت ثبت می‌شود |
| ۱۵ | پوش + پایش Actions | کامیت `…` و ران `…` — نتیجه در بند بعد |

### فایل‌های جدید

| فایل | نقش |
|---|---|
| `app/src/main/java/com/bigrocket/service/Forensics.kt` | دفتر همیشه‌روشن + رأی خودکار + snapshot |
| `app/src/main/java/com/bigrocket/service/StallMonitor.kt` | ماشین حالت «سکوت ترافیک» + `ReasonCounters` |
| `app/src/main/java/com/bigrocket/service/HevLogTail.kt` | tail و تحلیل لاگ خود هیو |
| `app/src/main/java/com/bigrocket/service/LogExporter.kt` | نوشتن گزارش در cache و share intent |
| `app/src/test/java/com/bigrocket/service/StallMonitorTest.kt` | ۶ تست |
| `app/src/test/java/com/bigrocket/service/ForensicsTest.kt` | ۸ تست |
| `docs/DropForensics-fa.md` | راهنمای کامل: چه ثبت می‌شود، چه کاری کاربر باید بکند، هر خط یعنی چه |

### تصمیم‌هایی که رد شدند (و چرا)

* **ثبت لاگ را همیشه و کامل روشن کردن** — محتوای کاربر (دامنه/مقصد/payload) را بی‌اجازه
  ذخیره می‌کرد. تفکیک شد: ساختاری همیشه، جزئیات با کلید کاربر.
* **گذاشتن `log-file` بدون آزمون نوشتن** — در هیو شکست logger فاتال است؛ می‌توانست تونل را
  از کار بیندازد. حالا اول نوشتن اثبات می‌شود، بعد مسیر داده می‌شود.
* **تزریق لاگر در لایهٔ native (`hev_logger_init` با کال‌بک)** — لازم نیست: خود هیو
  `log-file` را پشتیبانی می‌کند. تغییر C یعنی ریسک بیلد native در هر دو ABI، برای چیزی که
  سورس خودش می‌دهد.
* **گذاشتن یک relay مشاهده‌گر بین hev و Xray** — وسوسه‌انگیز بود (دید تک‌تک جلسات)، ولی یک
  hop جدید در مسیر داده = منبع بالقوهٔ باگ جدید در همان چیزی که می‌خواهیم اندازه بگیریم.
  لاگ خود هیو همان شاهد را می‌دهد، بدون دست زدن به مسیر داده.
* **اقدام به «رفع» علت‌های احتمالی جدید در همین چرخه** — بدون شاهد، تغییر بیشتر یعنی دوباره
  حدس زدن. این چرخه فقط چشم می‌سازد.

### ۹.۱۰.۱ نتیجهٔ CI — چهار ران قرمز پشت سر هم، سپس سبز

| ران | مرحلهٔ شکست | علت دقیق | اصلاح |
|---|---|---|---|
| `50638947550` | `Unit tests` (arm64) و `Build …apk` (armeabi) | یک خط کامپایل: در `HevLogTail` نوشته بودم `$totalLineCount` در رشته‌قالب کاتلین؛ کاتلین برای فراخوانی تابع `${…}` می‌خواهد | `${totalLineCount()}` |
| `50640249634` | `Unit tests` | **کد اپ کامپایل شد** (armeabi سبز شد)؛ فقط سورس تست: در `ForensicsTest` آرگومان‌های `assertTrue` جابه‌جا بود (پیام و شرط) | ترتیب درست |
| `50641685272` | `Unit tests` | سه شکست: (۱) تست خودم در `StallMonitorTest` انتظار `NONE` داشت ولی `HEARTBEAT` هم مجاز است؛ (۲ و ۳) `MuxRetransmitReachTest` و `SeparatorTlsOverAddressTunnelTest` | (۱) به `assertNotEquals(STALL, …)` تغییر کرد؛ (۲ و ۳) **فلکی بار-محور** |
| `50644569053` | — | **همه سبز** | — |

**شاهد فلکی بودن دو تست، نه حدس:** همان ران `50641685272` را با همان کامیت دوباره اجرا
کردم (`rerun-failed-jobs`). نتیجه: از سه شکست، فقط تست خودم ماند و آن دو تست
(`278 tests completed, 1 failed`) **پاس شدند** با کدِ کاملاً یکسان. هر دو روی سوکت‌های
localhost با تایمر و «رادیوی با پهنا محدود» کار می‌کنند و تحت بار هم‌زمان سه job حساس‌اند.
تصمیم: کدشان دست نخورد (تست‌های یکپارچگی داده‌اند و ارزش دارند)؛ در گزارش به‌عنوان شناخته‌شده
ثبت شد تا اگر بعداً قرمز شدند، کسی دنبال رگرسیون نگردد.

**ران نهایی: `50644569053` (کامیت `26bbb56`)** — سه job سبز:
`arm64-v8a` (۶۷۷ ثانیه، شامل ۲۷۸ تست)، `armeabi-v7a` (۴۵۲ ثانیه)، `Sign & publish` (۲۹ ثانیه).

**ریلیز:** [`v1.7.0-aether-b16`](https://github.com/alisport1384/ARN/releases/tag/v1.7.0-aether-b16)
— `BigRocket 1.7.0-aether (16)`، یک‌بار-نوشته (قاعدهٔ چرخهٔ قبل):

```
e41576710affde0ab5190bf80cea66898620410d1d13f252edac1aaf3520d4d6  BigRocket-arm64-v8a.apk     (46,238,809 B)
832d34910a534129e6a8a78134928faab89c0fa2f0e8de625f578d627e4bf82c  BigRocket-armeabi-v7a.apk   (45,632,619 B)
beeab214d6b7fe505f731f97aec8d37aa3bc3707365c292d93cc1772e0f51ae9  SHA256SUMS.txt
```

### ۹.۱۰.۲ کاری که کاربر باید بکند (خلاصهٔ عملی)

1. `b16` را نصب کند (upgrade معمولی).
2. منو ← «ثبت لاگ» روشن (این سطح جزئیات را هم فعال می‌کند).
3. استفادهٔ عادی تا لحظهٔ قطع؛ همان لحظه نوتیفیکیشن «قطع اتصال ثبت شد» می‌آید.
4. منو ← «ارسال گزارش عیب‌یابی…» و ارسال فایل.

راهنمای کامل: `docs/DropForensics-fa.md` (چه ثبت می‌شود، هر خط یعنی چه، چه چیزی را این ابزار
ثابت نمی‌کند).

### ۹.۱۰.۳ تست‌های ناپایدار (فلکی) — شاهد و تصمیم

ران `50646174997` (کامیت مستندسازی `e5b8f5b`، **بدون هیچ تغییر در کد اپ**) روی
`arm64-v8a > Unit tests` قرمز شد: `MuxRetransmitReachTest > oneSilentlyDroppedFrame…`.
همین تست در ران `50644569053` سبز بود و در ران `50641685272` هم پس از `rerun-failed-jobs`
سبز شد. یعنی همان کامیت، سه نتیجه.

**علت واقعی (از شمارهٔ خط پیام خطا، `MuxRetransmitReachTest.kt:123`):**

```kotlin
assertEquals("the frame must actually have been dropped", 1, dropped.get())
```

تست، فریم شمارهٔ **۴۰۰** را دور می‌ریخت. بدنهٔ ۳ مگابایتی بسته به اندازهٔ chunk و coalescing
ممکن است **کمتر از ۴۰۰ فریم** تولید کند؛ در آن صورت `dropped` صفر می‌ماند و تست می‌شکند —
و بدتر: در همان حالت، **تست بدون آنکه چیزی را امتحان کند سبز می‌شد**. پس این هم فلکی بود و
هم یک دروازهٔ بی‌اثر.

اصلاح: اندیس ثابت با شرط «اولین فریم از فریم ۶۴ به بعد» عوض شد (`DROP_AFTER`)، که همیشه
سوراخ را در میانهٔ بدنه می‌اندازد و به تعداد فریم‌ها وابسته نیست.

`SeparatorTlsOverAddressTunnelTest` (یک بار `AEADBadTagException`) هم روی همان مسیر
«loss → replay» کار می‌کند و یک بار، فقط زیر بار، قرمز شد. **این یکی دست نخورد** و به‌عنوان
مورد باز ثبت می‌شود: اگر دوباره دیده شد، یعنی replay در mux می‌تواند یک chunk را تکراری/خراب
تحویل دهد و آن وقت باید جدی گرفته شود (مسیر باندل، نه تک‌مسیره).

**تصمیم CI:** یک بار retry برای مرحلهٔ تست، با `::warning::` و ارجاع به همین بند. دلیل:
دروازه‌ای که با شانس سبز/قرمز می‌شود دیگر دروازه نیست، ولی حذف تست هم غلط بود؛ شکست واقعی
هر دو تلاش را قرمز می‌کند، پس رگرسیون قطعی پنهان نمی‌شود و ناپایداری هم در خلاصهٔ ران دیده
می‌شود. برای تگ ریلیز هم اثری ندارد: `b16` منتشر شده و قاعدهٔ «انتشار یک‌بار» جلوی بازنویسی
آپلودهایش را می‌گیرد (این ران خودش این را ثابت کرد: `Sign & publish` در ران بعدی باید
warning بدهد و تگ را دست نزند).

### ۹.۱۰.۴ دروازهٔ «انتشار یک‌بار» در عمل + ران سبز پایانی

ران `50647903893` (کامیت `a7353ea`، شامل اصلاح تست mux و retry اعلام‌شدهٔ مرحلهٔ تست):
**هر سه job سبز** — `arm64-v8a`، `armeabi-v7a`، `Sign & publish both APKs`.

و در همان ران، job انتشار دقیقاً همان کاری را کرد که قاعدهٔ چرخهٔ قبل می‌گفت:

```
2026-12-20T16:16:59  ::warning::release v1.7.0-aether-b16 already exists and is left
                     untouched; bump versionCode to publish this build
```

با بازخوانی API تأیید شد که sha256 آپلودهای `b16` **بدون تغییر** ماندند:

```
e41576710affde0ab5190bf80cea66898620410d1d13f252edac1aaf3520d4d6  BigRocket-arm64-v8a.apk
832d34910a534129e6a8a78134928faab89c0fa2f0e8de625f578d627e4bf82c  BigRocket-armeabi-v7a.apk
beeab214d6b7fe505f731f97aec8d37aa3bc3707365c292d93cc1772e0f51ae9  SHA256SUMS.txt
```

یعنی دقیقاً همان مشکلی که در `b13`/`b14` رخ می‌داد (دو بایت متفاوت زیر یک URL) دیگر ممکن
نیست — و این بار با شاهد، نه با ادعا.

---

## ۹.۱۱ علتِ «باز هم وسط کار قطع شد» پیدا شد — و اشتباهِ تشخیصِ قبلی

این بند از دو لاگِ خودِ کاربر (نسخهٔ `b16`، `detail` روشن) استخراج شده؛ هیچ‌کدام حدس نیست و
هر ادعا خطِ شاهد دارد.

### ۹.۱۱.۱ زنجیرهٔ شاهد: پورت ورودیِ زنجیره پینگ‌پنگ می‌خورد

```
03:41:00.649  [engine] switch: wantHev=true usingHev=false ready=true mode=XRAY entry=1821 activeEntry=1819
03:41:00.678  [engine] hev start: entry=1821 ...
03:41:00.679  [engine] switch: wantHev=true usingHev=true  ready=true mode=XRAY entry=1839 activeEntry=1821
03:41:00.680  [engine] hev restarting for the new entry port 1839 (old 1821)
03:41:00.693  [engine] hev start: entry=1839 ...
03:41:01.427  [engine] switch: ... entry=1821 activeEntry=1839
03:41:01.428  [engine] hev restarting for the new entry port 1821 (old 1839)
```

دو `hev start` با فاصلهٔ **۲ میلی‌ثانیه** و یک‌بار `activeEntry=1819` که هیچ‌وقت پورتِ ورودیِ آن
زنجیره نبوده. در ۶ دقیقه، شمارندهٔ `engine_switch=12` — یعنی ۱۲ بار `HevTunnel.stop()` +
`HevTunnel.start()`. هر ری‌استارت **همهٔ** جلسه‌های TCP و UDP را با هم می‌کشد؛ این همان چیزی
است که کاربر به‌صورت «وسط کار قطع شد» می‌بیند، در حالی که v2rayNG (که موتور بسته ندارد که
عوض کند) وصل می‌ماند.

علتِ ریشه‌ای در کد: سه جای مختلف به یک سؤال («آیا مرحلهٔ Psiphon، ورودیِ زنجیره است؟») سه جوابِ
متفاوت می‌دادند — `XrayPsiphonHop.ready` در collector آمادگی، `isRunning()` در
`applyUpstreamChoice` و `ensureXrayOuterPsiphonStage`، و یک `true` بی‌قید در شاخهٔ «hop روشن
است». `isRunning()` از لحظهٔ spawn شدن true است، ولی `ready` فقط وقتی که تونل واقعاً سرویس
می‌دهد؛ پس در طول establishment این پرچم بالا و پایین می‌رفت و هر بار پورتِ ورودی جابه‌جا می‌شد.

### ۹.۱۱.۲ اشتباهِ تشخیصِ قبلی: «hev ۱۵۱ جلسه را خودش بست» غلط بود

گزارشِ قبلی (`b16`) بر اساس شمارندهٔ `hev_io_timeout` نوشته بود «hev روی تایم‌اوت خودش ۱۵۱
جلسه را بست». بازخوانیِ همان فایل **به‌ازای pointer** نشان داد:

```
جلسه‌های دارای io timeout : 35
  از آن‌ها UDP             : 28
  از آن‌ها TCP             : 0
  (۷ موردِ بی‌نوع: خطِ «session new» آن‌ها از پنجرهٔ نگه‌داری بیرون افتاده بود)
```

یعنی آن هزاران خط `io timeout`، **انقضای جریان‌های UDP** بود، نه کشتنِ جلسه‌های TCP. با
سیاستِ فعلیِ زنجیره (UDP مسدود) هر جریان QUIC/DNS بی‌پاسخ می‌ماند و روی تایمرِ خودش منقضی
می‌شود — کارِ عادی، نه قطعِ اتصال. این تفکیک در نسخهٔ بعد اضافه شد (`hev_tcp_timeout` در برابر
`hev_udp_timeout`) تا رأی گزارش دیگر پروتکل را اشتباه نگوید.

### ۹.۱۱.۳ تصمیم: رلهٔ ورودیِ ثابت (به‌جای حدس زدن و debounce کردن)

هیچ‌کدام از راه‌حل‌های «نرم» کافی نبود: هر `debounce`/`hysteresis` فقط تعداد ری‌استارت‌ها را
کم می‌کند، ولی جابه‌جاییِ مشروعِ پورت (مثلاً بالا آمدنِ Psiphon بعد از اتصال) همچنان جلسه‌های
زنده را می‌کشت. پس انقلاب ساختاری شد:

```
hev ──پورتِ ثابت :1849──► ChainEntryRelay ──► (1821 مرحلهٔ Psiphon | 1839 Xray) ──► سرور
```

`ChainEntryRelay` یک splice شفاف TCP است: hev همیشه `127.0.0.1:1849` را می‌گیرد، و «جابه‌جاییِ
ورودی» فقط `setTarget()` است. جلسه‌های باز، upstreamِ خودشان را نگه می‌دارند تا خودشان بسته
شوند (رفتارِ یک پروکسیِ واقعی) و فقط اتصال‌های جدید از ورودیِ تازه می‌روند. ری‌استارتِ hev روی
جابه‌جاییِ ورودی از این پس **لازم نیست**.

دربارهٔ خودِ رله، چون در مسیر داده است: یک حلقهٔ non-blocking با `Selector` و دو بافر ۱۶KB برای
هر جلسه (نه thread-per-session؛ `Dispatchers.IO` سقف ۶۴ thread دارد و روی همین گوشی با صدها
جلسه قفل می‌شد)، **بدون هیچ تایم‌اوت idle/read/write** (رله‌ای که تایم‌اوت اختراع کند، خودش
علتِ گزارشِ قطع بعدی می‌شود)، با حفظِ half-close، سقفِ ۴۰۰ جلسه با خطِ صادقانه در لاگ (نه
بیرون‌انداختنِ بی‌صدا)، و در صورت شکستِ bind، بازگشتِ خودکار به رفتار قبلی (dial مستقیمِ ورودی).

### ۹.۱۱.۴ تغییرهای کد در این چرخه

| فایل | تغییر |
|---|---|
| `ChainEntryRelay.kt` (نو) | رلهٔ ورودیِ ثابت: splice غیرمسدودشونده، `setTarget()`، بی‌تایم‌اوت، half-close، سقفِ جلسه |
| `BigRocketVpnService.kt` | `chainEntryPort` جدا شد از پورتی که hev می‌گیرد؛ `ensureChainRelay()`/`stopChainRelay()`؛ سه فراخوان به یک predicate واحد (`XrayPsiphonHop.isTunnelReady()`) رسیدند؛ `relayTarget/relayOpen/relayRefused/relayRepoints` در snapshot |
| `HevLogTail.kt` | نگاشت pointer→پروتکل از خطوط debug؛ `hev_tcp_timeout` / `hev_udp_timeout` / `hev_timeout_unknown_kind`؛ چرخشِ لاگ با ۳ نسل (`.1`..`.3`) و ضمیمه‌شدنِ هر سه در گزارش |
| `Forensics.kt` | رأیِ تفکیک‌شده (TCP در برابر UDP)؛ «جابه‌جاییِ ورودی بدون ری‌استارت» به‌عنوان موفقیت؛ راهنمای خواندنِ سربرگ به‌روز شد |
| `app/build.gradle.kts` | `versionCode = 17` (قاعدهٔ انتشار یک‌بار: `b16` بسته و دست‌نخوردنی است) |
| تست‌ها | `ChainEntryRelayTest` (۵ تست)، `HevLogTailTest` (۴ تست)، ۲ تستِ جدید و ۱ تستِ اصلاح‌شده در `ForensicsTest` |

### ۹.۱۱.۵ تأییدِ محلی قبل از CI (تا CI «کامپایلرِ اول» نباشد)

در این چرخه برای اولین بار شد مسیرِ داده را قبل از push واقعاً اجرا کردیم: `kotlinc 2.0.21` روی
JVM، با stub برای `Forensics`/`AppLogger`/`android.*`. نتیجه:

```
ChainEntryRelay (۲۰ بررسی)   همه PASS
  • انتقالِ ساده، ۲۰۰KB رفت‌وبرگشتِ بایت‌به‌بایت (len=200002)
  • setTarget: جلسهٔ زنده روی upstream قدیمی ماند، اتصال تازه به upstream جدید رفت
  • half-close حفظ شد (پاسخ بعد از shutdownOutput رسید)
  • ورودیِ مرده فقط همان اتصال را می‌کشد، رله سالم می‌ماند
  • سقفِ جلسه: دومی رد شد، جلسهٔ نگه‌داشته‌شده بیرون نیفتاد
  • ۱۲۰ جلسهٔ هم‌زمان: ۰ خطا، و پس از بستن همه، open=0
HevLogTail (۱۸ بررسی)        همه PASS  (تفکیک TCP/UDP، نسل‌های چرخش، سقفِ خطوط)
Forensics رأی‌ها (۹ بررسی)    همه PASS  (شاملِ «UDP تنها هرگز ادعای قطع نمی‌کند»)
```

یک باگِ واقعی هم همین‌جا قبل از CI گرفته شد: ثابتِ `MAX_GENERATIONS` در ویرایشِ قبلی از فایل
افتاده بود و کامپایل نمی‌شد — اگر CI کامپایلرِ اول بود، یک رانِ قرمزِ بی‌مورد می‌گرفتیم.

### ۹.۱۱.۶ رانِ CI و انتشار `b17`

ران `50701064197` (کامیت `67a05f3`):

```
armeabi-v7a              success
arm64-v8a                success
Sign & publish both APKs success
```

و انتشار از قاعدهٔ «یک‌بار» پیروی کرد — `versionCode` به ۱۷ رفت، پس این بار تگ جدید ساخته شد
و بستهٔ قبلی دست‌نخورده ماند:

```
v1.7.0-aether-b17  2026-12-21T00:42:41Z
  BigRocket-arm64-v8a.apk     46,251,097  sha256:261e69f7…2619fb3
  BigRocket-armeabi-v7a.apk   45,644,907  sha256:9ee3eb8d…6e896e298
  SHA256SUMS.txt                    182   sha256:4e4ea557…48fff137
v1.7.0-aether-b16  (بدون تغییر)
  BigRocket-arm64-v8a.apk     sha256:e4157671…3520d4d6
  BigRocket-armeabi-v7a.apk   sha256:832d3491…627e4bf82c
  SHA256SUMS.txt              sha256:beeab214…2e0f51ae9
```

یعنی `b16` دست‌نخورده ماند و `b17` بستهٔ تازهٔ خودش را دارد؛ هیچ URLی دو بایتِ متفاوت زیر یک
نام ندارد.

### ۹.۱۱.۷ چه چیزی هنوز باز است (صادقانه)

* **این اصلاح، قطعِ ناشی از ری‌استارت را حذف می‌کند، نه هر قطعِ ممکن را.** اگر پس از `b17`
  گزارشِ تازه‌ای بیاید که در آن `engine_switch=0` و `hev restarting` صفر بود ولی `STALL` یا
  `hev_tcp_timeout` داشت، آن قطع از جنسِ دیگری است (upstream/سرور/شبکه) و همان گزارش باید
  تصمیم بعدی را بدهد.
* **رله یک hop اضافه در مسیر داده است.** عمداً بدونِ تایم‌اوت و با `Selector` نوشته شد تا هزینهٔ
  آن یک memcpy باشد، ولی اگر روی همین گوشی مصرفِ CPU یا throughput مشکلی نشان داد، اولویتِ
  اندازه‌گیری با `hevRx/hevTx` و آمارِ رله است، نه حدس.
* **UDP همچنان مسدود است** (سیاستِ زنجیره). این کارِ این چرخه نبود؛ ولی حالا لاگ آن را به‌عنوان
  «انقضای عادیِ UDP» می‌شمارد و با قطعِ TCP قاطی نمی‌کند.
* `SeparatorTlsOverAddressTunnelTest` هنوز همان موردِ بازِ چرخهٔ قبل است (بند ۹.۱۰.۳).

---

## ۹.۱۲ چرخهٔ «استریپ لوکیشن/پینگ» + «حذف لاگ خودکار، همه‌چیز در لاگ داخلی اپ»

درخواستِ کاربر (فارسی، خلاصه): «در مسیر Direct + Xray یک بخشِ کوچک بالای وضعیت اتصال بگذار که
لوکیشن و ms را هر چند ثانیه چک کند (موقت است، ممکن است بعداً کنسلش کنم)» + «لاگ اتوماتیک و ارسال
گزارش را حذف کن و به لاگ داخلی خودِ اپ منتقل کن» + «الان وضعیت اتصال بهتر است؛ اگر مشکلی بود با
لاگ خودِ اپ می‌فرستم».

### ۹.۱۲.۱ استریپ لوکیشن/پینگ (موقت)

* **جا**: داخل کارتِ اتصال، بالای `tvVpnStatus` (`exitStatusRow` در `activity_main.xml`).
* **دیده می‌شود فقط** وقتی مسیرِ انتخاب‌شده `Direct + Xray` است (`upstreamChoice == XRAY`); در
  بقیهٔ مسیرها `gone` است تا دکمهٔ اتصال برای بقیهٔ کاربران جابه‌جا نشود.
* **از داخلِ تونل اندازه‌گیری می‌شود**، نه از Wi-Fi گوشی: `ExitStatusProbe` یک handshake کاملِ
  SOCKS5 به listenerِ ورودیِ زنجیره می‌زند (1839 Xray یا 1821 مرحلهٔ Psiphon اگر زنده باشد) و
  زمانِ CONNECT تا `1.1.1.1:443` را می‌گیرد؛ لوکیشن هم با یک GET سادهٔ HTTP از همان تونل به
  `ip-api.com` و در صورت نبودِ جواب `ipinfo.io` خوانده می‌شود. دلیل: هیچ‌کس جز خودِ تونل نمی‌داند
  خروجی کجاست (کانفیگ فقط لبهٔ Cloudflare را می‌داند و مرحلهٔ Psiphon دوباره جابه‌جایش می‌کند).
* **هزینه**: هر ۵ ثانیه (فقط وقتی Activity در حالت started است و VPN بالا؛ در `onStop` کامل
  متوقف می‌شود) یک TCP connect؛ لوکیشن تا ۶۰ ثانیه cache می‌شود (endpointهای رایگان rate-limit
  دارند و لوکیشن هر ۵ ثانیه عوض نمی‌شود). هیچ تایم‌اوتِ نامحدود و هیچ پرتابِ exception: خطا به
  مقدار تبدیل می‌شود («بدون پاسخ») و یک خط در لاگ.
* **حذفش آسان است** (خواستهٔ «موقت»): بلوکِ `updateExitStrip` + سه فیلد View + ردیفِ layout +
  فایل `ExitStatusProbe.kt` — هیچ‌جای دیگری به آن وابسته نیست.

### ۹.۱۲.۲ لاگ خودکار و ارسال گزارش: حذف شد، همه‌چیز در لاگ داخلی اپ

پیش از این چرخه، دو سیستمِ لاگ موازی داشتیم: `AppLogger` (داخلی، با کلیدِ «ثبت لاگ») و `Forensics`
(همیشه‌روشن، با فایلِ `forensics.log`، خلاصه/رأیِ خودکار و «ارسال گزارش عیب‌یابی…»). کاربر گفت
دومی حذف شود و اطلاعاتش داخلِ اولی برود — و همین انجام شد:

| حذف شد | جایگزین |
|---|---|
| نوشتنِ همیشگیِ `forensics.log` (+ نسل `.1`) | هیچ‌چیز خودکار نوشته نمی‌شود؛ با «ثبت لاگ» خاموش، **صفر** خط ثبت می‌شود |
| رینگ‌بافر و `exportText()` و خلاصه/رأیِ خودکارِ `Forensics` | همان رویدادها با همان tagها («engine»، «supervisor»، «relay»، «hev»، «STALL»، …) مستقیم در `AppLogger` |
| `LogExporter` + آیتمِ منوِ «ارسال گزارش عیب‌یابی…» + `FileProvider`/`file_paths.xml` | آیتمِ «ذخیره لاگ…» (SAF) که کلِ لاگِ داخلی را در یک فایل می‌دهد؛ کاربر همان را می‌فرستد |
| بخش‌های `[forensics]` و `[hev-native]` در خروجی | یک سربرگ کوتاه + یک تایم‌لاینِ واحد از لاگِ اپ |
| چرخش ۳ نسلیِ لاگِ hev | یک نسل (خطوطِ مهم همان لحظه در لاگِ اپ آینه می‌شوند) |

چه چیزهایی **باقی ماند** چون رفتارِ کاربرند نه لاگ: تشخیصِ سکوتِ تونل (`StallMonitor`) که پیامِ
«تونل بی‌صدا شد» را می‌دهد، شمارنده‌های `reasons` برای یک خطِ snapshot، و آینه‌کردنِ خطوطِ مهمِ
لاگِ خودِ hev (انقضای TCP، شکستِ connect) در لاگِ اپ.

**یک باگِ واقعی که در همین مسیر پیدا و رفع شد**: در `Sample`، شرطِ «اخطار را نفرست» با
`nowMs - lastStallNotifyAt >= 10min` سنجیده می‌شد و `lastStallNotifyAt` با مقدارِ اولیهٔ ۰ یعنی
«هرگز» یکسان گرفته می‌شد؛ نتیجه: **اولین** سکوتِ هر نشست (همان که کاربر بیشتر از همه گزارش
می‌کند) هیچ اخطاری نمی‌داد. حالا `lastStallNotifyAt == 0L` به‌معنای «هنوز اخطار نداده‌ایم» است.

### ۹.۱۲.۳ تأییدِ محلی (قبل از CI)

`kotlinc 2.0.21` + JUnit روی JVM، با همان فایل‌های واقعیِ سورس (نه بازنویسی تست):

```
ExitStatusProbeTest   ۱۰ تست OK   (شاملِ یک سرورِ SOCKS5 قلابی: handshake واقعی، خواندنِ geo،
                                   cache، و اینکه connect ردشده «مقدار» برمی‌گرداند نه exception)
ForensicsTest          ۹ تست OK   (حذفِ گزارش، «خاموش = هیچ خطی»، STALL و اخطارِ یک‌باره، clear)
HevLogTailTest         ۵ تست OK   (تفکیک UDP/TCP، یک نسل چرخش، رسیدنِ timeout به لاگِ اپ)
ChainEntryRelayTest    ۵ تست OK   (رلهٔ چرخهٔ قبل، دست‌نخورده)
StallMonitorTest       ۶ تست OK
```

سه خطای واقعی همین‌جا قبل از CI گرفته شد: `byteArrayOf` با Int (نیاز به `toByte()`)،
`geoRequests.set { }` روی یک property (نیاز به انتساب)، و افتادنِ `MAX_GENERATIONS` در ویرایشِ
قبلی. پیام: CI نباید اولین کامپایلر باشد.

### ۹.۱۲.۴ رانِ CI و انتشار `b18`

ران `50774441041` (کامیت `eddf8b7`) — حداقل یکی از معماری‌ها زودتر از دیگری تمام شد، ولی هر سه
job سبز:

```
armeabi-v7a               success
arm64-v8a                 success
Sign & publish both APKs  success
```

انتشار (قاعدهٔ «یک‌بار»: `versionCode` → ۱۸):

```
v1.7.0-aether-b18  2026-12-21T10:06:25Z
  BigRocket-arm64-v8a.apk     46,251,041  sha256:7284edab…   (تازه)
  BigRocket-armeabi-v7a.apk   45,644,851  sha256:b57ca0c0…   (تازه)
  SHA256SUMS.txt                    182
v1.7.0-aether-b17  (بدون تغییر: 261e69f7… / 9ee3eb8d…)
```

### ۹.۱۲.۵ اگر بعداً خواستی حذفش کنی (استریپ)

حذفِ کامل در چهار جا: ردیفِ `exitStatusRow` در `activity_main.xml`، بلوکِ `updateExitStrip` و سه
فیلدِ View و `EXIT_REFRESH_MS` در `MainActivity`، و فایلِ `service/ExitStatusProbe.kt` (+ تستش).
هیچ منطقِ تونل/لاگ به آن وصل نیست.

---

## ۹.۱۳ «ms داریم ولی سایت باز نمی‌شود» — تشخیص از روی لاگِ خودِ کاربر + گزینه‌های لوکیشنِ سریع

### ۹.۱۳.۱ شاهدها (لاگِ `newlog.log.txt`، نسخهٔ `b18`)

```
17:56:52  [ExitProbe] probe recovered: 🇧🇬 Sofia, BG · 6 ms
17:57:02  [XrayConfig] built: vless/ws -> 172.67.102.46:443
17:57:02  [XrayConfig] policy: dns=https://1.1.1.1/dns-query (fallback https://8.8.8.8/dns-query)
          app/dns: failed ... Post "https://1.1.1.1/dns-query":
             tls: failed to verify certificate: x509: cannot validate certificate for 1.1.1.1
                  because it doesn't contain any IP SANs           (۶۷ بار)
             context deadline exceeded                             (۸۳ بار)
          transport/internet/websocket: failed to dial to 172.67.102.46:443 > EOF  (۷۶ بار در ۱۷:۵۶)
```

سه نتیجهٔ قطعی:

1. **عددِ ms دروغ بود.** خروجی بلغارستان است و ۶ میلی‌ثانیه از ایران ممکن نیست. علتش ساختارِ
   زنجیره است: در `vless/ws` کلاینت لحظه‌ای که WebSocket به **لبهٔ CDN** بالا می‌آید پاسخِ SOCKS را
   «موفق» می‌دهد، نه وقتی که مقصدِ نهایی وصل شود. پس نوار، فاصلهٔ تا لبه را نشان می‌داد (۶–۹ ms) و
   همیشه سبز بود، حتی وقتی هیچ بایتی از تونل برنمی‌گشت. **حدسِ کاربر درست بود: ms دروغ بود.**
2. **اشکالِ واقعی، DNS بود.** DoH روی `https://1.1.1.1/dns-query` خطای گواهی می‌داد (سروری که
   جواب می‌داد گواهیِ بدونِ IP SAN داشت) و fallbackِ `8.8.8.8` هم timeout می‌شد: یعنی **نام‌ها حل
   نمی‌شدند** و بی‌DNS هیچ سایتی باز نمی‌شود، هرچند یک CONNECT به IP جواب می‌دهد.
3. **لایهٔ انتقال هم ناپایدار بود**: ۷۶ بار `websocket ... > EOF` در یک دقیقه. این یکی سمتِ سرور/CDN
   است (IP کلادفلر `172.67.102.46`، پورت ۴۴۳) و از اپ قابلِ رفع نیست؛ ابزارش همان «اسکنِ Clean IP»
   و تغییرِ IP/پورتِ سرور است که در اپ هست.

### ۹.۱۳.۲ اصلاح‌های `b19`

| موضوع | قبل | بعد |
|---|---|---|
| عددِ ms | زمانِ پاسخِ SOCKS (تا لبهٔ CDN) | **زمان تا اولین بایتِ پاسخِ واقعی** (`www.gstatic.com/generate_204` از داخلِ تونل)؛ اگر بایتی برنگشت، «بدون پاسخ» و یک خطِ صریح در لاگ |
| پیامِ خطا | «timeout» | تفکیکِ «ورودی وصل نشد» از «تونل جواب نداد» (`no end-to-end response`) |
| DoH پیش‌فرض | `https://1.1.1.1/dns-query` | `https://cloudflare-dns.com/dns-query` + fallback `https://dns.google/dns-query` |
| DoHِ ذخیره‌شده | IPِ خالی می‌ماند | `migrateLegacyDoh()` همان سرویس را به فرمِ نامی می‌برد (1.1.1.1→cloudflare-dns.com، 8.8.8.8→dns.google، 9.9.9.9→dns.quad9.net، AdGuard هم همین‌طور) |

تست‌های جدید: `ExitStatusProbeTest` یک مورد گرفت که **دقیقاً همین باگِ کاربر** است (سرورِ SOCKS
دست‌دادن را قبول می‌کند ولی بایتی نمی‌فرستد → نباید عدد بدهد)، و `XrayTuningDnsTest` (۶ تست) برای
پیش‌فرض‌ها و migrate. اجرای محلی: `ExitStatusProbeTest` ۱۱، `XrayTuningDnsTest` ۶، `ForensicsTest` ۹،
`HevLogTailTest` ۵، `ChainEntryRelayTest` ۵، `StallMonitorTest` ۶ — همه سبز.

### ۹.۱۳.۳ گزینه‌های «لوکیشنِ رایگانِ سریع‌تر از سایفون»

جمع‌بندیِ تحقیق (جزئیات و منابع در `docs/FreeExit-Options-fa.md`):

* **Cloudflare WARP** — بی‌سقف و رایگان، سریع‌ترین؛ Xray خودش outboundِ `wireguard` دارد و `wgcf`
  کلیدهای رایگان می‌دهد. کشور قابلِ انتخاب نیست (تقریبی، با endpoint). اگر UDP throttle بود، نسخهٔ
  MASQUE روی ۴۴۳.
* **Proton VPN Free** — بی‌سقف، ۱۰ کشور، و **فایلِ WireGuard قابلِ دانلود** از پنل؛ انتخابِ کشور
  ممکن است، سرعتِ WireGuard خوب.
* **hide.me Free** — بی‌سقف، ۸ لوکیشن، ولی کند.
* **Windscribe Free** — ۱۰GB/ماه، ۱۰ کشور.
* **VPNBook** — کانفیگِ رایگانِ WireGuard در ۵ کشور، بدونِ حساب؛ پایداری‌اش متغیر.
* **Psiphon** — برای «عبور» بهترین، برای «سرعت» بدترین؛ به‌عنوان آخرین راه نگه داشته شود.

پیشنهادِ فنی: یک hopِ جدیدِ **WireGuard** در همین اپ (کنارِ Psiphon) که کانفیگِ WARP یا Proton را
بگیرد؛ زیرساختِ hop از قبل هست و کارِ اصلی، تبدیلِ `.conf` به outboundِ `wireguard` در
`XrayConfigBuilder` است. تصمیمِ ساختش با کاربر است (در پاسخِ همین چرخه پرسیده شد).

### ۹.۱۳.۴ رانِ اولِ `b19` قرمز شد — و درسش

ران `50824504003` (کامیت `ffcacfe`): `arm64-v8a` **failure**، `armeabi-v7a` success، انتشار
`skipped` (چون یکی از دو معماری نیامد). لاگِ job:

```
XrayConfigBuilderTest > client json keeps proxy outbound but replaces inbounds routing and sockopt FAILED
XrayTuningTest > defaults mirror the profile that works in v2rayng FAILED
```

علت: هر دو تست **رشته‌های قدیمیِ DoH را hardcode کرده بودند** (`https://1.1.1.1/dns-query`)، و با
تغییرِ پیش‌فرض‌ها به فرمِ نامی، ادعایشان غلط شد — تست درست داشت کارش را می‌کرد، انتظارش کهنه بود.
اصلاح: هر دو حالا با `XrayTuning.DEFAULT_DNS_URL` / `DEFAULT_FALLBACK_DNS_URL` مقایسه می‌کنند تا
دیگر با تغییرِ پیش‌فرض نشکنند.

**چرا فقط روی یک معماری؟** منابع یکسان است، پس تفاوت از خودِ تست نیست؛ محتمل‌ترین توضیح این است که
در jobِ `armeabi-v7a` خروجیِ `testDebugUnitTest` کش/up-to-date شده و اجرا نشده. این را به‌عنوان
«مشکوک» ثبت می‌کنم، نه «اثبات‌شده» — ولی نتیجه یکی است: نباید به سبز بودنِ یک job اعتماد کرد وقتی
همان لحظه jobِ دیگر قرمز است.

**درسِ فرآیندی (تکرارِ همان اشتباهِ چرخهٔ قبل):** تست‌های `app/src/test/java/com/bigrocket/`
بیرون از پکیجِ `service` هستند و در اجرای محلیِ من با `kotlinc` نیامده بودند. این بار برای همان دو
فایل یک هارنسِ محلی ساختم (`org.json` واقعی + JUnit) و بعد از اصلاح اجرا کردم:
`XrayTuningTest` ۵ تست OK، `XrayConfigBuilderTest` ۱۵ تست OK. از این به بعد، هر تغییری در
پیش‌فرض‌های `XrayTuning` باید این دو را هم محلی اجرا کند.

### ۹.۱۳.۵ انتشار `b19`

| قلم | مقدار |
|---|---|
| کامیت | `ffcacfe` (اصل) + `3d1215d` (اصلاحِ تست‌های کهنه) |
| ران سبز | `50827472582` — `arm64-v8a` ✅، `armeabi-v7a` ✅، `Sign & publish both APKs` ✅ |
| انتشار | `v1.7.0-aether-b19` — ۲۰۲۶-۱۲-۲۱T۱۵:۰۸:۳۹Z |
| arm64-v8a | `BigRocket-arm64-v8a.apk` — ۴۶٫۲۵۱٫۰۴۱ بایت — `c59b1030191f91e0e0d0305902711d3ad22c01a8af17bd641cef69c4d380856c` |
| armeabi-v7a | `BigRocket-armeabi-v7a.apk` — ۴۵٫۶۴۴٫۸۵۱ بایت — `0073c05ad31de4b54ebe5e58f0d1462df638f0d5fb3afe0ef5f96d1e591b532d` |
| SHA256SUMS.txt | `6b623f7be79b91319a42f5bade403e6ef012f6f94af0d3d1e17edd3bef8de4db` |

`b18` دست‌نخورده ماند (یک `versionCode` = یک انتشار).

## ۱۰) b20 — خروجی Proton (WireGuard) کنار Psiphon

### ۱۰.۱ درخواست (نقل عین جمله‌ها)

> «Warp همین الان داخل برنامه هست تووی بخش direct+aether. فقط لوکیشن نداره. و برای اون من دارم
> از لوکیشن سایفون استفاده میکنم. انتخاب من free proton چون گفتی سرعتش خوبه. پس 2 تا انتخاب
> داریم: سایفون(خاموش پیشفرض) دوم زیرش پروتون (خاموش پیش‌فرض). اضافه کن بهش میخوام سرعتش رو
> تست بگیرم. وقتی تموم شد به مود direc+aether هم اضافش کن. عینا همونه مثل سایفون.»

### ۱۰.۲ تصمیم‌های طراحی و دلیلشان

| تصمیم | دلیل |
|---|---|
| Proton به‌صورت **تونل مستقل** (هستهٔ دوم Xray با outbound `wireguard`) پیاده شد، نه هاپ داخل زنجیره | WireGuard روی UDP به یک peer ثابت است؛ تونل Aether (TCP) و زنجیرهٔ SOCKS نمی‌توانند آن را حمل کنند. Psiphon می‌توانست چون `UpstreamProxyURL` دارد. |
| UDP هم به خروجی Proton منتقل می‌شود | برخلاف Psiphon، outbound وایرگارد UDP را نیتیو حمل می‌کند؛ اگر DNS/QUIC روی مسیر قبلی می‌ماند، لوکیشن واقعی از طریق resolver لو می‌رفت. |
| ورودی زنجیره فقط پس از **اثبات درخواست واقعی** عوض می‌شود (`ProtonEgress.ready`) | همان درس Psiphon: «سوئیچ روشن» ≠ «مرحله سرویس‌دهنده»؛ و یک خروجیِ بسته نباید تونل سالم را از کار بیندازد. |
| `wantHev` و `currentChainState()` و `probeChain()` هم Proton را «آماده» حساب می‌کنند | Proton حمل‌ونقل مستقل است؛ نگه‌داشتن TUN تا تأیید Aether/Xray، کاربر را با خروجی سالم و ترافیک صفر تنها می‌گذاشت. |
| یک خروجی در هر لحظه: روشن‌کردن Proton، Psiphon را **در همان `write`** خاموش می‌کند (و UI برعکسش را) | دو خروجی هم‌زمان = نصف شدن سرعت + کشور خروجی غیرقابل‌استدلال. |
| پارسر `.conf` دست‌نویس و تست‌شده | ورودی از کلیپ‌بورد است: CRLF، کامنت، کلید کوچک/بزرگ، فیلدهای Amnezia. هر شکست باید جملهٔ فارسی باشد نه `IndexOutOfBounds`. |
| resolver خود پروتون (`DNS = 10.2.0.1`) استفاده نشد | DoH خود برنامه از داخل تونل اجرا می‌شود؛ resolver غیرقابل‌اثبات فقط حالت شکست خاموش اضافه می‌کند. |

### ۱۰.۳ تست‌های محلی

- `ProtonWireGuardConfigTest` — **۱۰/۱۰** (پروفایل استاندارد، CRLF+کامنت، endpoint بی‌پورت،
  IPv6 در براکت، peer دوم نادیده، clamp شدن MTU، چند آدرس، presharedKey، خطاهای ناقص، نبودِ کلید در
  `describe()`).
- `ProtonEgressConfigTest` — **۷/۷** (تنها outbound واقعی `wireguard`، نبود `proxy`/`bonding-chain`/
  `dialerProxy`، کلید/endpoint/keepAlive، endpoint پیش‌حل‌شده، UDP→proton و ۵۳→`dns-out`، DoH،
  loopback+udp، نبودِ تداخل پورت ۱۸۲۳).
- بدون رگرسیون: `XrayConfigBuilderTest` ۱۵/۱۵، `XrayTuningTest` ۵/۵.

**باگ‌هایی که همین تست‌ها گرفتند (و درست شدند):** پارسر در ابتدا مقادیر **peer دوم** را روی
peer اول بازنویسی می‌کرد (شمارندهٔ `peerBlocks` جایش را گرفت)، و انتظار تست برای clampِ MTU
جابه‌جا بود (۹۰۰۰→۱۴۲۰ و ۱۲۰→۱۲۸۰).

### ۱۰.۴ ران و انتشار

| قلم | مقدار |
|---|---|
| کامیت | `906ea56` |
| ران | `50835990161` — `arm64-v8a` ✅، `armeabi-v7a` ✅، `Sign & publish both APKs` ✅ (بدون ران قرمز، برخلاف b19) |
| انتشار | `v1.7.0-aether-b20` — ۲۰۲۶-۱۲-۲۱T۱۵:۵۱:۲۲Z |
| arm64-v8a | ۴۶٫۲۷۱٫۵۲۱ بایت — `196b79b6f08114865732f51716d41f903e1ed4b1ae07866d212c91c0a92c6015` |
| armeabi-v7a | ۴۵٫۶۶۵٫۳۳۱ بایت — `57652849619ffa330ab175e1ef0c800c30d10c2d71b5e93e0cf25cb931d1c9da` |
| SHA256SUMS.txt | `c14c3d0961e4dd7a89a471764d9597e36bcea910ae6890bfbfdc5962d7c3ddc5` |

`b18` و `b19` دست‌نخورده ماندند (یک `versionCode` = یک انتشار).

### ۱۰.۵ آنچه کاربر باید بداند (و در `docs/ProtonExit-fa.md` مفصل آمده)

1. Proton **نمی‌تواند** داخل تونل Aether/WARP بنشیند (WireGuard روی UDP است، تونل Aether روی
   TCP). پس وقتی Proton روشن است، خروجی = کشور Proton و Aether/Xray در مسیر نیستند.
2. برای گرفتن سرعت واقعی: مرحله را روشن کن، کانفیگ را بچسبان، VPN را وصل کن، «تست سرعت خروجی» را
   بزن؛ بعد Psiphon را روشن و دوباره تست کن — هر دو از همان ورودیِ فعال اندازه می‌شوند.
3. اگر UDP پروتون روی اپراتور بسته باشد، پیام مشخص می‌آید («احتمالاً UDP به سرور پروتون بسته
   است») و مسیر قبلی دست‌نخورده می‌ماند.
