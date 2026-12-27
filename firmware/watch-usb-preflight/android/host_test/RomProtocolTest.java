package com.ghost.preflight;

import java.util.Arrays;
import java.util.List;

public final class RomProtocolTest {
    private static int count;
    private static void check(boolean ok) {
        count++;
        if (!ok) throw new AssertionError("test " + count);
    }
    private static void reject(Runnable r) {
        count++;
        try { r.run(); } catch (IllegalArgumentException e) { return; }
        throw new AssertionError("expected rejection " + count);
    }
    private static byte[] sec(int flag, int crypt, int key, int chip, int status) {
        byte[] f = new byte[32];
        f[0]=1; f[1]=0x14; f[2]=24;
        for (int i=0;i<4;i++) f[8+i]=(byte)(flag >>> (8*i));
        f[12]=(byte)crypt; f[13]=(byte)key; f[20]=(byte)chip; f[28]=(byte)status;
        return f;
    }
    public static void main(String[] args) {
        byte[] sync = RomProtocol.syncRequest();
        check(sync.length==46 && sync[0]==(byte)0xc0 && sync[1]==0 && sync[2]==8 && sync[3]==36 && sync[9]==7 && sync[12]==0x20 && sync[45]==(byte)0xc0);
        for(int i=13;i<45;i++) check(sync[i]==0x55);
        sync[2]=0x02; check(RomProtocol.syncRequest()[2]==8);
        check(Arrays.equals(RomProtocol.securityRequest(), new byte[]{(byte)0xc0,0,0x14,0,0,0,0,0,0,(byte)0xc0}));
        byte[] sr={1,8,4,0,7,7,0x12,0x20,0,0,0,0};
        check(RomProtocol.validSync(sr));
        sr[4]=sr[5]=sr[6]=sr[7]=0; check(!RomProtocol.validSync(sr));
        check(!RomProtocol.validSync(new byte[10]));
        check(RomProtocol.assess(sec(0,0,0,9,0))==RomProtocol.Result.SECURITY_CLEAR);
        check(RomProtocol.assess(sec(0,0,0,2,0))==RomProtocol.Result.HOLD_CHIP);
        for(int i=0;i<32;i++) check(RomProtocol.assess(sec(1<<i,0,0,9,0))==RomProtocol.Result.HOLD_SECURITY);
        for(int i=1;i<8;i++) check(RomProtocol.assess(sec(0,i,0,9,0))==RomProtocol.Result.HOLD_CRYPTO);
        check(RomProtocol.assess(sec(0,0,1,9,0))==RomProtocol.Result.HOLD_CRYPTO);
        check(RomProtocol.assess(sec(0,0,0,9,1))==RomProtocol.Result.HOLD_RESPONSE);
        byte[] bad=sec(0,0,0,9,0); bad[31]=1; check(RomProtocol.assess(bad)==RomProtocol.Result.HOLD_RESPONSE);
        bad=sec(0,0,0,9,0); bad[2]=23; check(RomProtocol.assess(bad)==RomProtocol.Result.HOLD_RESPONSE);
        check(RomProtocol.assess(new byte[31])==RomProtocol.Result.HOLD_RESPONSE);
        RomProtocol.Slip d=new RomProtocol.Slip();
        check(d.feed(new byte[]{(byte)0xc0,1,(byte)0xdb},3).isEmpty());
        List<byte[]> f=d.feed(new byte[]{(byte)0xdc, (byte)0xdb,(byte)0xdd,(byte)0xc0},4);
        check(f.size()==1 && Arrays.equals(f.get(0),new byte[]{1,(byte)0xc0,(byte)0xdb}));
        check(d.atBoundary());
        reject(()->new RomProtocol.Slip().feed(new byte[]{1},1));
        reject(()->new RomProtocol.Slip().feed(new byte[]{(byte)0xc0,(byte)0xdb,4},3));
        reject(()->new RomProtocol.Slip().feed(new byte[]{(byte)0xc0,(byte)0xdb,(byte)0xc0},3));
        byte[] flood=new byte[66]; flood[0]=(byte)0xc0; reject(()->new RomProtocol.Slip().feed(flood,flood.length));
        byte[] many=new byte[4097]; Arrays.fill(many,(byte)0xc0); reject(()->new RomProtocol.Slip().feed(many,many.length));
        check(!new RomProtocol.Slip().atBoundary());
        System.out.println(count+" checks passed");
    }
}
