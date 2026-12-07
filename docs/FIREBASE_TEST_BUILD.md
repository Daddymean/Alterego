# Configured Android test builds

The ordinary CI APK deliberately has no Firebase project configuration. Use a dedicated Firebase **test** project/account and synthetic data until account isolation, cloud consent and historical upgrades are validated. No production credentials should be placed in the repository or APK.

1. Create or reuse a dedicated Android debug keystore on a trusted computer. Do not use a production signing key:
   ```sh
   keytool -genkeypair -keystore alterego-test.keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Alterego Test,O=Android,C=US"
   gh secret set ALTEREGO_TEST_KEYSTORE_B64 --repo Daddymean/Alterego --body "$(base64 < alterego-test.keystore | tr -d '\n')"
   keytool -list -v -keystore alterego-test.keystore -storepass android -alias androiddebugkey
   ```
   Keep a secure copy. This key is for testing only. Never share the private key or its Base64 in chat. If using an existing dedicated debug key, do not overwrite it.
2. In Firebase Project settings, register Android package `com.aistudio.mirrorpersona.zkvypw` and add both SHA-1 and SHA-256 from keytool. Enable Google in Authentication > Sign-in method, then download the updated google-services.json. It must contain the web OAuth client. The existing app expects named Firestore database `ai-studio-android-alterego-34903207-3a0c-4fe2-bfeb-a4a5fa7d5f36`; configure it and review/deploy the repository rules before using cloud features. Do not open database access publicly. If App Check is enforced, register the test device's debug token privately, not in source or chat.
3. Upload the updated config directly to GitHub Actions secrets:
   ```sh
   gh secret set ALTEREGO_GOOGLE_SERVICES_JSON --repo Daddymean/Alterego < google-services.json
   ```
   Alternatively paste the JSON into the repository Actions secret of that name. Firebase client configuration is compiled into APKs; it is not a server credential. Do not supply service-account JSON or a privileged key.
4. After merge, manually run **Firebase configured test APK** on main. The fingerprints-only mode needs only the test key. Normal mode first verifies the credential-free build and then builds/lints the configured APK and verifies its signer. It does not exercise real sign-in, configured UI tests, cloud access or device installation. Download only the artifact from a successful run and verify its recorded commit, hash and signing fingerprint. Ordinary PR CI remains secret-free.
5. The current CI APK uses a runner-generated debug certificate, which may differ. Android will reject an incompatible in-place upgrade. Do not uninstall any data-bearing installation. Use an independent test device/profile where possible. No release-readiness claim.

Firebase setup: https://firebase.google.com/docs/android/setup
Google sign-in: https://firebase.google.com/docs/auth/android/google-signin
