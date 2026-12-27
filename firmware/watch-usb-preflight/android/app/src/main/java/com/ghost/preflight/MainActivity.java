package com.ghost.preflight;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends Activity {
    private static final String PERMISSION="com.ghost.preflight.USB_PERMISSION";
    private UsbManager manager;
    private UsbDevice requested,working;
    private TextView status;
    private Button read;
    private CheckBox manual;
    private boolean running,visible;
    private final AtomicBoolean cancel=new AtomicBoolean();
    private final BroadcastReceiver receiver=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent intent){
            UsbDevice d=Build.VERSION.SDK_INT>=33?intent.getParcelableExtra(UsbManager.EXTRA_DEVICE,UsbDevice.class)
                :intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            if(PERMISSION.equals(intent.getAction())){
                if(requested==null)return;
                if(!UsbRomReader.sameAttachment(requested,d)){requested=null; read.setEnabled(!running); status.setText("HOLD: permission result did not identify the selected attachment."); return;}
                requested=null;
                status.setText(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED,false)
                        && manager.hasPermission(d) && UsbRomReader.sameAttachment(d,UsbRomReader.onlyMatching(manager))
                        ?"Permission granted. Confirm ROM mode and tap Read again."
                        :"HOLD: USB permission not granted or device changed.");
                read.setEnabled(!running);
            } else if(UsbManager.ACTION_USB_DEVICE_DETACHED.equals(intent.getAction())){
                if(running)cancel.set(true);
                if(UsbRomReader.sameAttachment(requested,d)){requested=null;read.setEnabled(!running);}
                manual.setChecked(false);
                status.setText("HOLD: USB detached. No automatic reconnect.");
            }
        }
    };
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        // No screenshots of metadata screen by other apps; no persistent state.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        manager=(UsbManager)getSystemService(USB_SERVICE);
        IntentFilter f=new IntentFilter(PERMISSION);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(receiver,f,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver,f);
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(24*getResources().getDisplayMetrics().density);
        box.setPadding(pad,pad,pad,pad);
        TextView title=new TextView(this); title.setText("GHOST • ROM metadata lab"); title.setTextSize(24);
        box.addView(title);
        TextView note=new TextView(this);
        note.setText("HOLD — metadata only. No firmware or backup access. Disconnect other USB devices. Fully power off your Waveshare 2.06. Hold BOOT before connecting the USB data cable to the Pixel, then release promptly after enumeration. Do not hold BOOT on a running app. If an added battery prevents full power-off, stop. Do not use this on another board. This test does not reset or flash.");
        box.addView(note);
        manual=new CheckBox(this); manual.setText("I manually entered ROM download mode on my Waveshare board.");
        box.addView(manual);
        read=new Button(this); read.setText("Read security metadata"); read.setOnClickListener(v->begin());
        box.addView(read);
        status=new TextView(this); status.setText("HOLD: no observation."); box.addView(status);
        setContentView(box);
    }
    @Override protected void onStart(){super.onStart();visible=true;}
    @Override protected void onStop(){
        visible=false;
        if(running){cancel.set(true);manual.setChecked(false);}
        super.onStop();
    }
    @Override protected void onDestroy(){
        cancel.set(true);unregisterReceiver(receiver);super.onDestroy();
    }
    private void begin(){
        if(running||requested!=null||!visible)return;
        if(!manual.isChecked()){status.setText("HOLD: confirm manual ROM mode first.");return;}
        UsbDevice d=UsbRomReader.onlyMatching(manager);
        if(d==null){status.setText("HOLD: exactly one supported native USB Serial/JTAG device required.");return;}
        if(!manager.hasPermission(d)){
            requested=d;read.setEnabled(false);
            // Explicit package-scoped immutable PendingIntent, per Android USB-host guide.
            Intent grant=new Intent(PERMISSION).setPackage(getPackageName());
            PendingIntent pi=PendingIntent.getBroadcast(this,0,grant,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_CANCEL_CURRENT);
            manager.requestPermission(d,pi);
            status.setText("Waiting for explicit USB permission.");return;
        }
        cancel.set(false);running=true;working=d;read.setEnabled(false);
        manual.setChecked(false);manual.setEnabled(false);
        status.setText("Reading fixed ROM metadata commands only…");
        new Thread(()->{
            String result;
            try{
                RomProtocol.Result r=new UsbRomReader(manager,d,cancel::get).read();
                switch(r){
                    case SECURITY_CLEAR: result="METADATA ONLY: ESP32-S3; security fields clear by strict gate. HOLD: capacity, exact board, partitions and recovery unverified. Do not flash.";break;
                    case HOLD_CHIP: result="HOLD: chip mismatch.";break;
                    case HOLD_SECURITY: result="HOLD: nonzero or unknown security flags.";break;
                    case HOLD_CRYPTO: result="HOLD: encryption or provisioning fields nonzero.";break;
                    default: result="HOLD: invalid ROM response.";
                }
            }catch(RuntimeException e){result="HOLD: USB or ROM session failed. No automatic retry.";}
            final String summary=result;
            runOnUiThread(()->{
                if(isDestroyed())return;
                running=false; working=null;manual.setEnabled(true);read.setEnabled(true);
                status.setText(cancel.get()||!visible?"HOLD: session interrupted. No automatic reconnect.":summary);
            });
        },"ghost-rom-metadata").start();
    }
}
