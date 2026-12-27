package com.ghost.preflight;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.SystemClock;
import java.util.Collection;
import java.util.List;
import java.util.function.BooleanSupplier;

/** One attachment; no reset, control transfer, JTAG, stub, generic or flash commands. */
final class UsbRomReader {
    static UsbDevice onlyMatching(UsbManager manager){
        Collection<UsbDevice> devices=manager.getDeviceList().values();
        if(devices.size()!=1)return null;
        UsbDevice d=devices.iterator().next();
        return exactDescriptor(d)?d:null;
    }
    static boolean sameAttachment(UsbDevice a,UsbDevice b){
        return a!=null && b!=null && a.getDeviceId()==b.getDeviceId()
                && a.getDeviceName().equals(b.getDeviceName()) && exactDescriptor(b);
    }
    private static boolean endpoint(UsbEndpoint e,int address,int type){
        return e.getAddress()==address && e.getType()==type && e.getMaxPacketSize()==64;
    }
    private static UsbInterface find(UsbDevice device,int id){
        for(int i=0;i<device.getInterfaceCount();i++){
            UsbInterface x=device.getInterface(i);
            if(x.getId()==id)return x;
        }
        return null;
    }
    private static UsbEndpoint findEndpoint(UsbInterface i,int addr,int type){
        for(int j=0;j<i.getEndpointCount();j++){
            UsbEndpoint e=i.getEndpoint(j); if(endpoint(e,addr,type))return e;
        }
        return null;
    }
    private static boolean iface(UsbInterface i,int cls,int sub,int protocol,int count){
        return i!=null && i.getAlternateSetting()==0 && i.getInterfaceClass()==cls
                && i.getInterfaceSubclass()==sub && i.getInterfaceProtocol()==protocol
                && i.getEndpointCount()==count;
    }
    static boolean exactDescriptor(UsbDevice d){
        if(d==null || d.getVendorId()!=0x303a || d.getProductId()!=0x1001
                || d.getDeviceClass()!=239 || d.getDeviceSubclass()!=2 || d.getDeviceProtocol()!=1
                || d.getConfigurationCount()!=1 || d.getInterfaceCount()!=3)return false;
        UsbInterface ctrl=find(d,0), data=find(d,1), jtag=find(d,2);
        return iface(ctrl,2,2,0,1) && findEndpoint(ctrl,0x82,UsbConstants.USB_ENDPOINT_XFER_INT)!=null
            && iface(data,10,2,0,2) && findEndpoint(data,0x01,UsbConstants.USB_ENDPOINT_XFER_BULK)!=null
            && findEndpoint(data,0x81,UsbConstants.USB_ENDPOINT_XFER_BULK)!=null
            && iface(jtag,255,255,1,2) && findEndpoint(jtag,0x02,UsbConstants.USB_ENDPOINT_XFER_BULK)!=null
            && findEndpoint(jtag,0x83,UsbConstants.USB_ENDPOINT_XFER_BULK)!=null;
    }
    private final UsbManager manager;
    private final UsbDevice device;
    private final BooleanSupplier canceled;
    private UsbDeviceConnection connection;
    private UsbInterface data;
    private UsbEndpoint in,out;
    UsbRomReader(UsbManager manager,UsbDevice device,BooleanSupplier canceled){
        this.manager=manager; this.device=device; this.canceled=canceled;
    }
    private boolean active(){
        return !canceled.getAsBoolean() && sameAttachment(device,onlyMatching(manager))
                && manager.hasPermission(device);
    }
    private void requireActive(){
        if(!active())throw new IllegalStateException("attachment lost");
    }
    RomProtocol.Result read(){
        boolean claimed=false;
        try{
            requireActive();
            data=find(device,1);
            in=findEndpoint(data,0x81,UsbConstants.USB_ENDPOINT_XFER_BULK);
            out=findEndpoint(data,0x01,UsbConstants.USB_ENDPOINT_XFER_BULK);
            connection=manager.openDevice(device);
            if(connection==null || !connection.claimInterface(data,false))throw new IllegalStateException("claim failed");
            claimed=true;
            requireActive();
            // No CDC SET_CONTROL_LINE_STATE or SET_LINE_CODING. Native USB does not require baud.
            byte[] sync=RomProtocol.syncRequest();
            if(connection.bulkTransfer(out,sync,sync.length,500)!=sync.length)throw new IllegalStateException("sync write failed");
            readSync();
            requireActive();
            byte[] request=RomProtocol.securityRequest();
            if(connection.bulkTransfer(out,request,request.length,500)!=request.length)throw new IllegalStateException("metadata request failed");
            RomProtocol.Result result=readSecurity();
            requireActive();
            return result;
        } finally {
            if(connection!=null){
                if(claimed)connection.releaseInterface(data);
                connection.close();
            }
        }
    }
    private List<byte[]> next(RomProtocol.Slip decoder,long deadline){
        requireActive();
        long remaining=deadline-SystemClock.elapsedRealtime();
        if(remaining<=0)throw new IllegalStateException("deadline");
        byte[] b=new byte[64];
        int n=connection.bulkTransfer(in,b,b.length,(int)Math.min(250,remaining));
        requireActive();
        // Android -1 includes deadline/error; do not silently retry a failed transfer.
        if(n<0||n>b.length)throw new IllegalStateException("USB read failed");
        return decoder.feed(b,n);
    }
    private void readSync(){
        RomProtocol.Slip decoder=new RomProtocol.Slip();
        long deadline=SystemClock.elapsedRealtime()+3000;
        int count=0;
        while(count<8){
            for(byte[] f:next(decoder,deadline)){
                if(++count>8 || !RomProtocol.validSync(f))throw new IllegalStateException("sync not recognized");
            }
        }
        if(!decoder.atBoundary())throw new IllegalStateException("trailing sync bytes");
    }
    private RomProtocol.Result readSecurity(){
        RomProtocol.Slip decoder=new RomProtocol.Slip();
        long deadline=SystemClock.elapsedRealtime()+3000;
        while(true){
            List<byte[]> frames=next(decoder,deadline);
            if(frames.isEmpty())continue;
            if(frames.size()!=1 || !decoder.atBoundary())throw new IllegalStateException("unexpected frames");
            return RomProtocol.assess(frames.get(0));
        }
    }
}
