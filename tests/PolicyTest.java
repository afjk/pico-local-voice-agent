package jp.localvoice.core;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class PolicyTest {
    static final long DT=20000000;
    static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    static short[] frame(int kind){
        short[] samples=new short[320];
        if(kind!=0)for(int i=0;i<samples.length;i++)samples[i]=(short)(i%2==0?kind:-kind);
        return samples;
    }
    static void pauseTest(int pause,boolean mic)throws Exception{
        ExecutorService lane=Executors.newSingleThreadExecutor();
        try{
            CountDownLatch resume=new CountDownLatch(1);
            AtomicReference<short[]> confirmed=new AtomicReference<>();
            Anticipation early=new Anticipation(lane,(pcm,t)->{
                try{resume.await(2,TimeUnit.SECONDS);}catch(InterruptedException e){throw new AssertionError(e);}
                if(t.valid)confirmed.set(pcm);
                return new Anticipation.Draft();
            });
            Vad v=new Vad(mic);
            int j=0;
            for(int i=0;i<14;i++)check(!early.add(v,frame(1000),++j*DT),"premature on first syllables");
            for(int i=0;i<pause;i++)check(!early.add(v,frame(0),++j*DT),"cut in pause");
            for(int i=0;i<9;i++)check(!early.add(v,frame(2200),++j*DT),"cut before resumed speech");
            resume.countDown();
            for(int i=1;i<=20;i++)check(early.add(v,frame(0),++j*DT)==(i==20),"hangover changed");
            early.confirm(v);
            check(early.used,"did not anticipate");
            check(early.discarded==(pause>=10?1:0),"stale ticket");
            check(Arrays.equals(v.pcm(),confirmed.get()),"recognition snapshot differs from endpoint");
            check(confirmed.get()[0]!=0 && confirmed.get().length==(14+pause+9+5)*320,"clipped");
            check(j*DT-v.last==400000000,"wrong end clock");
        }finally{lane.shutdownNow();}
    }
    static void phrases(String text,String... expected){
        List<String> got=new ArrayList<>();
        Phrase p=new Phrase();
        for(char c:text.toCharArray()){String t=p.take(c);if(t!=null)got.add(t);}
        String tail=p.finish(true);
        if(tail!=null)got.add(tail);
        check(got.equals(Arrays.asList(expected)),"phrases "+got);
    }
    static void repeatedPauses()throws Exception{
        ExecutorService lane=Executors.newSingleThreadExecutor();
        try{
            AtomicReference<short[]> result=new AtomicReference<>();
            Anticipation a=new Anticipation(lane,(pcm,t)->{result.set(pcm);return new Anticipation.Draft();});
            Vad v=new Vad(false);
            int j=0;
            for(int repeat=0;repeat<4;repeat++){
                for(int i=0;i<12;i++)check(!a.add(v,frame(1200),++j*DT),"early reply");
                for(int i=0;i<14;i++)check(!a.add(v,frame(0),++j*DT),"cut on pause");
            }
            while(!a.add(v,frame(0),++j*DT))check(j<200,"endpoint");
            a.confirm(v);
            check(a.discarded==2 && !a.used,"fallback missing");
            check(Arrays.equals(v.pcm(),result.get()),"stale fallback");
        }finally{lane.shutdownNow();}
    }
    static void forced()throws Exception{
        ExecutorService lane=Executors.newSingleThreadExecutor();
        try{
            Anticipation a=new Anticipation(lane,(pcm,t)->new Anticipation.Draft());
            Vad v=new Vad(true);
            int j=0;while(!a.add(v,frame(1800),++j*DT))check(j<600,"VAD did not terminate");
            a.confirm(v);
            check(!a.used,"used unconfirmed partial for long input");
        }finally{lane.shutdownNow();}
    }
    public static void main(String[] args)throws Exception{
        for(boolean mic:new boolean[]{false,true})for(int i=0;i<20;i++)pauseTest(i,mic);
        repeatedPauses();forced();
        phrases("好きな色は、青です。","好きな色は、","青です。");
        phrases("夜空の向こうにはがきが見えます。","夜空の向こうにはがきが見えます。");
        phrases("空を見上げると「左、右！」と聞こえます。","空を見上げると「左、右！」と聞こえます。");
        phrases("距離は12,000キロです。","距離は12,000キロです。");
        phrases("こんにちは。何を知りたいですか？","こんにちは。","何を知りたいですか？");
        phrases("青です","青です");
        phrases("二人の大事な思い出だね。どんな夜だった？聞かせて。",
                "二人の大事な思い出だね。","どんな夜だった？");
        phrases("うれしいね。夕暮れの空に、青が残ってる。","うれしいね。","夕暮れの空に、青が残ってる。");
        phrases("冬の澄み切った夜空を見上げていると、遠くの星まで、見えそうだね。次は？",
                "冬の澄み切った夜空を見上げていると、","遠くの星まで、","見えそうだね。");
        Phrase truncated=new Phrase();
        StringBuilder heard=new StringBuilder();
        for(char c:"静かだね。もう少しだけ、このまま".toCharArray()){
            String part=truncated.take(c);
            if(part!=null)heard.append(part);
        }
        check(truncated.finish(false)==null && heard.toString().equals("静かだね。"),"partial follow-up");
        System.out.println("Pause/resume, forced endpoint and phrase checks OK");
    }
}
