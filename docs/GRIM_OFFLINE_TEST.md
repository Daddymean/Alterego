# Offline Grim test

This is a text-only test screen exposed by the unconfigured startup path. It needs
no Firebase project, Supabase project, API key, or login. On supported devices the
first Gemini Nano download can require connectivity. There is no remote inference
fallback, and the screen does not read or write either journal database.

The latest 40 successful exchanges are stored with explicit notes in one
app-private file sealed with Android Keystore AES-GCM. Nothing is uploaded.
At most three recent exchanges go to AICore for
context, along with the latest message. Clear chat removes the saved conversation
only. Voice, cloud sync, and signed-in companion changes are out of scope.

## Pixel acceptance (synthetic text only)

1. Install the standard unconfigured CI APK and open **Chat with Grim**. If Android
   reports a signing conflict, keep any data-bearing install; do not uninstall it
   or clear its storage to force this test.
2. Check model status. If needed, tap **Download model** while online, then confirm
   Ready. If unavailable, update Android and AICore and use **Check again**.
3. Turn on airplane mode and separately check that Wi-Fi is off. Ask a synthetic
   question, then ask a follow-up. Verify both replies without networking.
4. Force-stop and relaunch. Open Grim and verify both exchanges are visible.
5. Confirm that opening and clearing Grim does not add, clear, or sync journal
   entries. On unsupported devices, confirm the journal remains available.

Record the device/OS, commit, APK SHA-256 and each result. Robolectric unit and UI
tests do not prove that AICore can generate on the physical Pixel.
