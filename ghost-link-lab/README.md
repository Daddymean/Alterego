# GHOST-LINK-01 HOLD standalone lab

A separate Android package: `com.aistudio.mirrorpersona.zkvypw.ghostlinklab20261227`. No journal, account, model, cloud or network permission. Existing Companion Gate/transport/wire codecs are compiled directly, not copied. This candidate never replaces daily Grim. Run `bash gradlew :ghost-link-lab:testDebugUnitTest :ghost-link-lab:assembleDebug :ghost-link-lab:lintDebug`. Debug signer is disposable: a new CI runner signer may not match an earlier lab APK. Do not uninstall daily Grim or any existing lab containing data.

## Physical test (after board recovery gate and safe approved flash)
1. Turn off Wi-Fi/mobile data, keep Bluetooth on. Install only isolated lab package.
2. Open Lab. Use Find and pair watch, select own physical board (Companion service), approve Android pairing. Pairing uses existing BLE architecture and Just Works, not MITM-proof. Never pair unknown devices. Select bonded watch.
3. Confirm Connected. Tap board once; phone offers explicit confirm. Confirm only your own physical tap. First tap cannot send a reply.
4. Tap again. Lab queues `Reply(turn=tap.seq,text="LAB OK",final=true)`. Phone showing queued is NOT a delivery receipt. Verify actual board display and record pass/fail.
5. Disconnect by power cycling board or turning Bluetooth off/on; keep lab foreground. Wait for reconnection, tap again; verify fresh display. Do not clear bonds or storage to recover. If disconnected during a reply, verify old reply is not shown on new tap.
6. Attempt unrelated bonded device: no Companion service means no accepted taps. Record board build SHA, lab SHA/signer, Android model/API, test date, result; no MAC, device IDs or real chats in report.

Physical pairing/reconnect remains not_run until Keith verifies. No actual device touched by CI. HOLD.
