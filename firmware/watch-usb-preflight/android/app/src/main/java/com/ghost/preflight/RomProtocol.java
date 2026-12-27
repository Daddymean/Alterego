package com.ghost.preflight;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Fixed ROM-only commands; no caller-supplied command code or payload is accepted. */
final class RomProtocol {
    enum Result { SECURITY_CLEAR, HOLD_CHIP, HOLD_SECURITY, HOLD_CRYPTO, HOLD_RESPONSE }
    private static final int DELIM=0xc0, ESC=0xdb;
    static byte[] syncRequest(){
        byte[] f=new byte[46];
        f[0]=(byte)DELIM; f[2]=8; f[3]=36;
        f[9]=7; f[10]=7; f[11]=0x12; f[12]=0x20;
        Arrays.fill(f,13,45,(byte)0x55); f[45]=(byte)DELIM;
        return f;
    }
    static byte[] securityRequest(){ return new byte[]{(byte)DELIM,0,0x14,0,0,0,0,0,0,(byte)DELIM}; }
    private static boolean header(byte[] f,int command,int payload){
        return f!=null && f.length==8+payload && f[0]==1 && (f[1]&255)==command
                && (f[2]&255)==payload && f[3]==0 && zero(f,f.length-4,f.length);
    }
    private static boolean zero(byte[] f,int start,int end){
        for(int i=start;i<end;i++) if(f[i]!=0)return false;
        return true;
    }
    static boolean validSync(byte[] f){
        // ROM returns nonzero value; stub returns zero (esptool sync detection).
        return header(f,8,4) && !zero(f,4,8);
    }
    static Result assess(byte[] f){
        if(!header(f,0x14,24))return Result.HOLD_RESPONSE;
        if(f[20]!=9 || !zero(f,21,24))return Result.HOLD_CHIP;
        if(!zero(f,8,12))return Result.HOLD_SECURITY;
        if(!zero(f,12,20))return Result.HOLD_CRYPTO;
        return Result.SECURITY_CLEAR;
    }
    static final class Slip {
        private final byte[] buf=new byte[64];
        private int size,total;
        private boolean started,escaped;
        List<byte[]> feed(byte[] b,int n){
            if(b==null||n<0||n>b.length||n>4096-total)throw invalid();
            total+=n;
            List<byte[]> result=new ArrayList<>();
            for(int i=0;i<n;i++){
                int v=b[i]&255;
                if(v==DELIM){
                    if(escaped)throw invalid();
                    if(size>0)result.add(Arrays.copyOf(buf,size));
                    size=0; started=true;
                } else {
                    if(!started)throw invalid();
                    if(escaped){
                        if(v==0xdc)v=DELIM;
                        else if(v==0xdd)v=ESC;
                        else throw invalid();
                        escaped=false;
                    }else if(v==ESC){escaped=true;continue;}
                    if(size==buf.length)throw invalid();
                    buf[size++]=(byte)v;
                }
            }
            return result;
        }
        boolean atBoundary(){return started&&!escaped&&size==0;}
        private IllegalArgumentException invalid(){return new IllegalArgumentException("HOLD: malformed or oversized response");}
    }
}
