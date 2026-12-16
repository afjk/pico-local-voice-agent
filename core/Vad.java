package jp.localvoice.core;

import java.util.Arrays;

/** 20 ms PCM frames. Keep pre-roll, reject short clicks and trailing room noise. */
final class Vad {
    static final int N=320, TAIL=20, PRE=40, MAX=500;
    final short[] data=new short[(MAX+PRE+TAIL)*N];
    int size, voiced, quiet, run;
    double noise=60, previous, high;
    final boolean mic;
    Vad(boolean microphone){mic=microphone;}
    long last;
    static double rms(short[] x,int offset,int n) {
        double sum=0, sum2=0;
        for(int i=offset;i<offset+n;i++){double v=x[i];sum+=v;sum2+=v*v;}
        return Math.sqrt(Math.max(0,(sum2-sum*sum/n)/n));
    }
    boolean add(short[] x,long end){
        // Remove microphone rumble with a first-order 150 Hz high-pass.
        if(mic){
            for(int i=0;i<N;i++){
                high=.945*(high+x[i]-previous);
                previous=x[i];
                x[i]=(short)Math.max(-32768,Math.min(32767,Math.round(high)));
            }
        }
        double energy=rms(x,0,N);
        double floor=mic?(voiced==0?6.0:4.0):170;
        double threshold=Math.max(floor,noise*(voiced==0?1.8:1.4));
        boolean loud=energy>threshold;
        if(voiced==0 && !loud) noise=.85*noise+.15*energy;
        int keep=mic?PRE:10;
        if(voiced==0 && size>=keep){
            System.arraycopy(data,N,data,0,(keep-1)*N);
            size=keep-1;
        }
        System.arraycopy(x,0,data,size++*N,N);
        if(loud){
            run++;
            if(voiced>0) voiced++;
            else if(run>=3) voiced=run;
            quiet=0; last=end;
        } else {
            run=0;
            if(voiced>0) quiet++;
        }
        if(quiet>=TAIL || size>=MAX+PRE) {
            if(voiced>=7) return true;
            size=voiced=quiet=run=0;
        }
        return false;
    }
    short[] pcm(){
        short[] result=Arrays.copyOf(data,(size-Math.max(0,quiet-5))*N);
        if(mic){
            int peak=1;
            for(short s:result)peak=Math.max(peak,Math.abs((int)s));
            float gain=Math.min(512f,16000f/peak);
            if(gain>1)for(int i=0;i<result.length;i++)result[i]=(short)Math.round(result[i]*gain);
        }
        return result;
    }
}
