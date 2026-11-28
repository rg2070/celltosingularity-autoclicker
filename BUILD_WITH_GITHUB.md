# Build the APK without installing Android Studio

This project includes a GitHub Actions workflow at `.github/workflows/build-apk.yml`.
It builds a debug APK in GitHub's hosted Android build environment.

1. Sign in to GitHub and create a **private** repository (for example `cell-farmer-calibration`).
2. Upload the contents of this project folder to the repository, preserving folder structure. Make sure `.github/workflows/build-apk.yml` is included.
3. Open the repository's **Actions** tab and select **Build calibration APK**.
4. If the workflow has not started automatically, choose **Run workflow**.
5. Wait for the run to finish successfully. Open the run and download the artifact named `cell-farmer-calibration-debug-apk`.
6. Extract the artifact; it contains `app-debug.apk`. Transfer it to the Android phone and install it.

GitHub account and repository upload are still required. This workflow does not mean the app has been tested on your phone. The app remains an experimental calibration prototype; use it only for supervised testing.
