# DepthWall

Kisi bhi normal photo ko 3D wallpaper banata hai. Phone jhukane par paas ki cheezein aur background alag-alag hilte hain.

- **AI depth, phone par hi:** Depth Anything V2 Small photo ki depth nikalta hai. App ke paas internet permission nahi hai.
- **Asli 3D:** GPU shader har pixel ke liye depth trace karta hai, aur object ke peeche ki chhupi jagah bhar deta hai.
- **Clock:** optional, sirf home screen par. Subject ke peeche ya aage, time aur date ke alag font (8 ya apni `.ttf`/`.otf` file) aur colour, position aur size preview me drag aur pinch se.
- **Smooth:** 30, 60 ya 120 fps ki limit, unlock animation aur home screen swipe.
- **Battery:** phone sthir ho to frame banna band. Screen band ho ya koi app khuli ho to sensor bhi band.

Android 9 ya naya chahiye.

## APK banana

`main` par push karte hi GitHub Actions APK banata hai: **Actions → Build APK → sabse naya run → DepthWall-apk** (zip ke andar APK).

Seedha APK link ke liye GitHub par **Releases → Draft a new release** kholein, naya tag (jaise `v1.0`) likhein aur **Publish release** dabayein. Kuch minute me `DepthWall.apk` usi release me lag jayegi.

Computer par: `./gradlew assembleRelease` (JDK 17 aur Android SDK 35).

## Apni signing key

Bina setup ke APK `app/test.keystore` se sign hoti hai. Yeh key repo me hai, isliye sirf testing ke liye hai. App dusron ko dene se pehle apni key banayein aur ye repository secrets set karein: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. Key badalne par purani app uninstall karni padti hai.

## Code

| File | Kaam |
|---|---|
| `DepthModel` | photo se depth (ONNX Runtime) |
| `DepthProcessor` | depth ki safai, edges, chhupa hua background |
| `assets/scene.frag` | 3D shader |
| `ClockLayout`, `ClockFonts` | clock ki jagah, size aur fonts |
| `SceneRenderer` | OpenGL, motion, kab draw karna hai |
| `DepthWallpaperService` | live wallpaper |
| `MainActivity` | preview aur settings |

## Licences

`depth_anything_v2_small_int8.onnx` is Depth Anything V2 Small (Apache 2.0, https://github.com/DepthAnything/Depth-Anything-V2), converted from the ONNX export at https://github.com/fabio-sim/Depth-Anything-ONNX with its MatMul weights changed to 8 bit. ONNX Runtime is MIT licensed. The clock fonts come from Google Fonts under the SIL Open Font License; the licence texts are in `app/src/main/assets/licences`. The demo picture is drawn by `scripts/make_demo.py`.
