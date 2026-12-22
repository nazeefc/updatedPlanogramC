# Planogram Mobile · Online comparison

## Windows par pehli baar setup

1. Android Studio mein project root open karo. Gradle JDK 17, Android SDK 35 aur Node.js 22.12+ use karo. Gradle sync complete hone do. Agar doosre PC par Java home error aaye, gradle.properties mein machine-specific org.gradle.java.home ko installed JDK 17 ke path se update karo.
   OneDrive path mein app ka generated build output Windows temporary folder ke PlanogramMobile-<hash>/app ke andar jayega. Isse Room/KSP generation ke waqt purane synced folders ke locks avoid hote hain. Android Studio mein Gradle sync karke Run use karo.

2. Android Studio ke Project view mein backend/.env.example ki copy **backend/.env** naam se banao. Sirf copy mein ADD API KEY replace karo. Quotes rehne do.

   ```dotenv
   GEMINI_API_KEY="ADD API KEY"
   ```

   File Git se ignored hai. Key APK, screenshot, chat ya Git mein mat daalo. Agar folder OneDrive se sync ho raha hai, secret file ki jagah PC ka GEMINI_API_KEY environment variable use kar sakte ho. Us case mein neeche wali command se --env-file=backend/.env hata do.
3. Terminal 1 (project root, PowerShell) mein backend start karo. npm install ki zarurat nahi hai.

   ```powershell
   node --env-file=backend/.env backend/server.mjs
   ```

   **OneDrive par recommended alternative** — .env file banaye bina Terminal 1 mein upar ki node command ki jagah ye commands chalao. Key masked prompt par paste karo. Har nayi terminal session mein dobara enter karni hogi.

   ```powershell
   $secret = Read-Host "Gemini API key" -AsSecureString
   $env:GEMINI_API_KEY = [System.Net.NetworkCredential]::new("", $secret).Password
   node backend/server.mjs
   ```

   "Planogram backend ready" aane do. Terminal ko chalu rakho. Startup sirf configuration check karta hai. Key aur model access first real comparison par verify honge.
4. Android Studio Device Manager se ek emulator start karo ya USB debugging enabled phone connect karke authorization accept karo. Device API 24+ aur arm64-v8a ya x86_64 hona chahiye.
5. Terminal 2 mein ye commands chalao.

   ```powershell
   adb devices
   adb reverse tcp:8787 tcp:8787
   adb reverse --list
   Invoke-RestMethod http://127.0.0.1:8787/health
   ```

   Device ke aage device status aur health mein ready True aana chahiye. Multiple devices par adb -s SERIAL reverse tcp:8787 tcp:8787 use karo. Agar adb PATH mein nahi hai toh PowerShell mein adb ki jagah & "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" use karo.
6. Android Studio toolbar mein app configuration aur wahi device select karke Run dabao. PC aur phone dono ka internet on hona chahiye.
7. Approved test data ho tabhi Displays mein ACH031 search karo. Details par planogram aur employee photo load hona check karo. Compare Online dabao aur disclosure padh kar confirm karo. Free Gemini service ko personal, sensitive ya confidential content mat bhejo. Agar data approved nahi hai toh neeche ke automated tests chalao. Missing photo ke saath button disabled rahega.
8. Result mein model name, cached analyses, coverage, compliance aur product cards check karo. Wapas aane ke liye Back use karo. USB reconnect ya emulator restart ke baad reverse command dobara chalao. Key badalne par backend restart karo.
9. Kaam hone par Terminal 1 mein Ctrl+C aur Terminal 2 mein adb reverse --remove tcp:8787 chalao.

## What gets sent

The app downloads the planogram, employee photo and reference images using Coil. The PC service accepts JPEGs, article numbers, product names and inferred shelf data. No employee name, original URL, store ID or raw EXIF field is sent by the client. Visible content in the image is still transmitted. Backend requests go to Google over HTTPS. Free quota depends on your [AI Studio project](https://aistudio.google.com/rate-limit). Check [data terms](https://ai.google.dev/gemini-api/docs/terms) and billing before use.

The service binds to PC loopback only. Use it on a trusted development PC and device. Other local apps may access the forwarded port. Do not expose this development service to the internet. Standalone field deployment needs an authenticated HTTPS service with per-user access controls and quotas, and an updated client endpoint.

## Results and troubleshooting

- Each article number counts once per display. CSV repeats are not facing counts. Plan positions are inferred from the approved image. A question mark means insufficient evidence.
- The app analyses one layout, then groups up to 12 articles in shelf order per full photo request. Uncertain detections with a box and reference get one additional crop pass per batch. Extras are requested once against the entire catalogue. Images can be difficult to read. Review the evidence before acting.
- Product match counts correct identities among known identities. Compliance counts correct identity, shelf, position and sufficient facings among judged rows. Coverage is judged compliance rows divided by planned unique articles. Extras are separate. With no judged items the score is unavailable.
- Identical tasks reuse validated observations in RAM for 30 minutes. Restarting the backend clears this cache. Android also stores temporary crops in app cache.
- HTTP 503 means Gemini is temporarily unavailable. For 500, 502, 503 or 504 the backend normally retries `gemini-2.0-flash` once and then tries `gemini-1.5-flash` up to twice, with increasing delays. A long Retry-After may skip a retry. The default primary model gets a 40-second response window to leave time for the backup within the 115-second server deadline. If both models stay busy, wait a minute and tap Retry. No app rebuild or key change is required.
- HTTP 429 on primary triggers fallback. If both are exhausted, wait for quota reset. For 403 check that your Gemini API key (starting with `AIzaSy...`) is valid and has API permissions enabled in Google AI Studio. For 404 verify model availability in AI Studio. For a connection error check the terminal, cable and ADB reverse. For image errors verify source URLs, access and phone internet. A failed task shows Retry without silently switching to offline results.
- For a controlled comparison, set `GEMINI_MODEL=gemini-2.0-flash` or `GEMINI_MODEL=gemini-1.5-flash` in `backend/.env` and restart between runs. This disables fallback. Remove that line to restore the default.

## Verification

Existing setup uses Compose, Room, manually constructed dependencies, JUnit 4 and instrumented Android tests. The online scoring tests use pure Kotlin. Node tests inject a fake Gemini transport. Neither command submits store images or needs a key.

```powershell
node --test backend/gemini.test.mjs
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
```

With one emulator connected, run the online UI checks without submitting any images to Gemini.

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=com.impulse.tamimi.tamimimerchandising.compliance.OnlineComparisonUiTest"
```

Device tests for the original offline engine require separate photo fixtures. For accuracy checks use authorized, independently labelled examples. Include ACG926 (single product), ACH031 (140 vs 185 ml), ACH027 (duplicates) and ACH050 (large catalogue). Compare the two fixed models and the offline export on the same images. Record false matches, misses, correct shelf, unclear rate, latency and quota. Keep review images separate from prompt tuning. The app's compliance score measures the display, not model accuracy.
