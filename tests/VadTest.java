package jp.localvoice.core;

import java.nio.*;
import java.nio.file.*;
import java.util.*;

public class VadTest {
    static final long FRAME=20_000_000L;
    public static void main(String[] args)throws Exception{
        Random r=new Random(1217);
        for(boolean mic:new boolean[]{true,false}){
            Vad v=new Vad(mic);
            for(int i=0;i<800;i++){
                short[] x=new short[320];
                for(int j=0;j<x.length;j++) x[j]=(short)(7*r.nextGaussian());
                if(i==120)x[45]=30000;
                if(v.add(x,i*FRAME))throw new AssertionError("silence or click");
            }
            for(String name:args){
                short[] data=read(name);
                v=new Vad(mic);
                int count=0;
                for(int pos=0;pos<data.length+320*30;pos+=320){
                    short[] x=new short[320];
                    if(pos<data.length)System.arraycopy(data,pos,x,0,Math.min(320,data.length-pos));
                    if(mic)for(int j=0;j<x.length;j++)x[j]=(short)(x[j]/10+6*r.nextGaussian());
                    long time=(pos/320+1)*FRAME;
                    if(v.add(x,time)){
                        if(time-v.last!=20*FRAME || v.pcm().length<480)throw new AssertionError("endpoint");
                        count++;v=new Vad(mic);
                    }
                }
                if(count!=1)throw new AssertionError(name+" splits="+count);
            }
        }
        System.out.println("VAD OK");
    }
    static short[] read(String name)throws Exception{
        ShortBuffer b=ByteBuffer.wrap(Files.readAllBytes(Paths.get(name))).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        short[] x=new short[b.remaining()];b.get(x);return x;
    }
}
