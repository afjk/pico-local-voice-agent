package jp.localvoice.core;

import android.media.*;
import android.os.Handler;
import android.os.Looper;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static java.nio.charset.StandardCharsets.UTF_8;

/** One local, half-duplex agent per VR host. Call public methods on the main thread. */
public final class VoiceAgent implements AutoCloseable {
    public interface Listener {
        void onReady(long initMs);
        void onState(String state);
        default void onLevel(int rms) {}
        void onResult(Result result);
        void onError(String message);
    }
    public static final class Result {
        public final String transcript, reply;
        public final String commandJson=null; // reserved, never interpret speech as commands
        public final long vadMs, asrMs, firstTokenMs, firstPhraseMs, firstSynthesisMs, firstAudioMs, generationMs;
        public final int tokens, phrases, blocks, discarded, underruns;
        public final boolean anticipated;
        public final long overlapMs, prefillMs, afterVadMs, outputMs, fullSynthesisMs, maxGapMs, holdMs;
        // Elapsed milestones use the monotonic clock. Work totals exclude other stages.
        public final long endpointMs, asrTailMs, llmTailMs, playReadyMs, toVoiceMs;
        public final long llmElapsedMs, llmFirstWorkMs, llmWorkMs, ttsElapsedMs, ttsWorkMs, queueWaitMs;
        public final double tokensPerSecond;
        Result(String input,String output,Stats s){
            transcript=input; reply=output;
            // Ordered, disjoint milestones from last voiced frame. Round positions
            // before differencing so the displayed intervals add up exactly.
            endpointMs=ms(s.endpoint-s.end);
            long recognition=Math.max(endpointMs,ms(s.recognized-s.end));
            long phrase=ms(s.phrase-s.end), pcm=ms(s.synth-s.end);
            long ready=ms(s.playReady-s.end);
            asrTailMs=recognition-endpointMs;
            llmTailMs=phrase-recognition;
            playReadyMs=ready-pcm;
            toVoiceMs=ms(s.audible-s.end)-ready;
            llmElapsedMs=ms(Math.max(s.phrase,s.textDone)-s.recognized);
            llmFirstWorkMs=ms(s.firstLlmNs);
            llmWorkMs=ms(s.llmNs);
            ttsElapsedMs=ms(s.ttsDone-s.phrase);
            ttsWorkMs=ms(s.ttsNs-s.queuedNs);
            queueWaitMs=ms(s.queuedNs);
            vadMs=ms(s.detect-s.end); asrMs=ms(s.recognized-s.asrStart);
            overlapMs=ms(Math.max(0,Math.min(s.detect,s.prefetched)-s.asrStart));
            prefillMs=ms(s.prefetched-s.recognized);
            holdMs=ms(Math.max(0,s.detect-s.prefetched));
            afterVadMs=ms(s.phrase-s.detect);
            outputMs=ms(s.audible-s.synth);
            fullSynthesisMs=ms(s.full-s.phrase);
            anticipated=s.anticipated; discarded=s.discarded; blocks=s.blocks;
            underruns=s.underruns;maxGapMs=ms(s.gap);
            firstTokenMs=ms(s.token-s.recognized); firstPhraseMs=ms(s.phrase-s.recognized);
            firstSynthesisMs=pcm-phrase; firstAudioMs=ms(s.audible-s.end);
            tokens=s.count; phrases=s.parts; generationMs=ms(s.decodeNs);
            tokensPerSecond=s.count<2 || s.decodeNs==0?0:(s.count-1)*1e9/(s.decodeNs);
        }
    }
    private static class Stats {
        long decodeNs,end,detect,recognized,token,phrase,synth,finalToken,audible;
        int count,parts,blocks,discarded,underruns;
        long asrStart,prefetched,full,gap;
        long endpoint,playReady,textDone,firstLlmNs,llmNs,ttsDone,ttsNs,queuedNs;
        boolean anticipated;
    }
    private static final int MAX_TOKENS=64; // 440 prompt + 64 reply fit the native 512-token context.
    private final Conversation opening;
    private final ExecutorService work=Executors.newSingleThreadExecutor();
    private final ExecutorService prefix=Executors.newSingleThreadExecutor();
    private final ExecutorService audio=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final AtomicInteger epoch=new AtomicInteger();
    private final Listener listener;
    private final Object lock=new Object();
    private volatile boolean closed, ready;
    private boolean loading;
    private AudioRecord recorder;
    private long ptr;
    private int rate;
    private volatile int loadedModel;
    private boolean instructOnly;
    private Conversation history;

    public VoiceAgent(Listener l){this(l,"あなたは星空の案内人。");}
    public VoiceAgent(Listener l,String role){
        listener=l;
        opening=new Conversation(role);
    }
    private static long clock(){return System.nanoTime();}
    private static long ms(long n){return Math.round(n/1e6);}
    private boolean active(int id){return !closed && epoch.get()==id;}
    private void check(int id){if(!active(id)) throw new CancellationException();}
    private void post(int id,Runnable r){main.post(()->{if(active(id)) r.run();});}
    private void status(int id,String s){post(id,()->listener.onState(s));}
    private void fail(int id,Throwable e){
        Throwable cause=e.getCause()!=null?e.getCause():e;
        post(id,()->listener.onError(cause.toString()));
    }
    public void initialize(File dir){initialize(dir,"qwen.gguf");}

    /** Choose an installed GGUF in the same app-local directory as ASR and TTS. */
    public void initialize(File dir,String llmFile){
        if(!"qwen.gguf".equals(llmFile) && !"qwen-1.7b.gguf".equals(llmFile) && !"qwen-4b.gguf".equals(llmFile))
            throw new IllegalArgumentException("Unknown local model filename");
        if(closed || loading || ready) throw new IllegalStateException("Already initialized or closed");
        loading=true;
        work.execute(()->{
            try{
                long t=clock();
                ptr=Engine.load(dir.getAbsolutePath().getBytes(UTF_8),
                    new File(dir,llmFile).getAbsolutePath().getBytes(UTF_8));
                rate=Engine.sampleRate(ptr);
                if(rate!=24000 && rate!=48000)throw new IOException("Unsupported irodori sample rate");
                // Only prefill the constant instruction. No sample or reply is cached.
                instructOnly=Engine.instructOnly(ptr);
                prefill(opening,"",false);
                loadedModel=Engine.modelVariant(ptr);
                long elapsed=ms(clock()-t);
                ready=true;
                main.post(()->{if(!closed) listener.onReady(elapsed);});
            } catch(Throwable e){
                if(ptr!=0){Engine.release(ptr);ptr=0;}
                main.post(()->{loading=false;if(!closed)listener.onError(e.toString());});
            }
        });
    }
    /** Identifies the loaded GGUF after onReady: 17, 40, or 0 for other/unknown. */
    public int loadedModel(){return ready&&!closed?loadedModel:0;}

    /** Continuous VAD until stop(). Host must already have RECORD_AUDIO permission. */
    public void start(){begin(null);}
    /** One reproducible turn, replays a 16 kHz mono utterance in real time through VAD. */
    public void test(short[] pcm){
        if(pcm==null || pcm.length<320 || pcm.length>160000) throw new IllegalArgumentException("Use 20 ms to 10 s PCM");
        begin(pcm.clone());
    }
    private void begin(short[] sample){
        if(!ready || closed) throw new IllegalStateException("Wait for onReady");
        stop();
        final int id=epoch.get();
        work.execute(()->{
            history=opening;
            try{
                do {
                    check(id);
                    status(id,sample==null?"listening":"sample");
                    final Conversation context=history;
                    Anticipation early=new Anticipation(prefix,(pcm,ticket)->prepare(id,context,pcm,ticket,sample==null));
                    Stats s=new Stats();
                    Anticipation.Draft draft;
                    try{
                        Vad vad=listen(id,sample,early,s);
                        check(id);
                        s.end=vad.last; s.detect=clock();
                        status(id,"recognizing");
                        draft=early.confirm(vad);
                        s.anticipated=early.used; s.discarded=early.discarded;
                    }finally{early.cancel();}
                    check(id);
                    String input=draft.input;
                    if(input.isEmpty()){
                        if(sample!=null)throw new IOException("No transcript");
                        continue;
                    }
                    if(draft.context==null){
                        if(sample!=null)throw new IOException("Utterance exceeds Qwen prompt budget");
                        status(id,"inputTooLong");
                        continue;
                    }
                    s.asrStart=draft.start; s.recognized=draft.recognized;s.prefetched=draft.prefetched;
                    s.llmNs=draft.prefetched-draft.promptStart;
                    status(id,"thinking");
                    String answer=reply(id,draft,s,sample==null);
                    check(id);
                    Result r=new Result(input,answer,s);
                    post(id,()->listener.onResult(r));
                    if(sample==null)Thread.sleep(160);
                }while(sample==null && active(id));
            }catch(CancellationException ignored){}catch(Throwable e){fail(id,e);}
            finally{releaseMic();history=opening;}
        });
    }
    public void stop(){
        epoch.incrementAndGet();
        releaseMic();
    }
    private void releaseMic(){
        synchronized(lock){
            if(recorder!=null){
                try{recorder.stop();}catch(IllegalStateException ignored){}
                recorder.release();recorder=null;
            }
        }
    }
    @Override public void close(){close(null);}

    /** On completion, the native engine and its workers are released. Callback runs on main. */
    public void close(Runnable released){
        if(closed){
            if(released!=null)throw new IllegalStateException("Already closed");
            return;
        }
        closed=true;
        stop();
        // Drain abandoned hypotheses and the playback worker before freeing JNI state.
        work.execute(()->{
            prefix.shutdown();audio.shutdown();
            for(ExecutorService lane:new ExecutorService[]{prefix,audio}){
                while(!lane.isTerminated()){
                    try{lane.awaitTermination(100,TimeUnit.MILLISECONDS);}
                    catch(InterruptedException ignored){}
                }
            }
            if(ptr!=0){Engine.release(ptr);ptr=0;}
            if(released!=null)main.post(released);
        });
        work.shutdown();
    }
    private Vad listen(int id,short[] sample,Anticipation early,Stats s) throws Exception {
        Vad v=new Vad(sample==null);
        short[] x=new short[Vad.N];
        if(sample!=null){
            long t=clock();
            for(int pos=0;pos<sample.length+(Vad.TAIL+2)*Vad.N;pos+=Vad.N){
                check(id);
                java.util.Arrays.fill(x,(short)0);
                if(pos<sample.length) System.arraycopy(sample,pos,x,0,Math.min(Vad.N,sample.length-pos));
                long end=t+(pos+Vad.N)*62500L;
                long wait=end-clock();
                if(wait>0) TimeUnit.NANOSECONDS.sleep(wait);
                if(early.add(v,x,end)){s.endpoint=clock();return v;}
            }
            throw new IOException("No speech in sample");
        }
        int chan=AudioFormat.CHANNEL_IN_MONO, fmt=AudioFormat.ENCODING_PCM_16BIT;
        AudioRecord a;
        synchronized(lock){
            check(id);
            recorder=a=new AudioRecord(MediaRecorder.AudioSource.UNPROCESSED,16000,chan,fmt,
                Math.max(6400,2*AudioRecord.getMinBufferSize(16000,chan,fmt)));
            a.startRecording();
            if(a.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IOException("Microphone unavailable");
        }
        try{
            int frames=0,peak=0;
            while(true){
                check(id);
                int n=a.read(x,0,x.length,AudioRecord.READ_BLOCKING);
                if(n!=x.length)throw new IOException("Microphone read failed: "+n);
                long end=clock();
                int rms=(int)Vad.rms(x,0,n);
                peak=Math.max(peak,rms);
                if(++frames%5==0){
                    final int level=peak;
                    post(id,()->listener.onLevel(level));
                    peak=0;
                }
                if(early.add(v,x,end)){s.endpoint=clock();return v;}
            }
        }finally{releaseMic();}
    }
    private Conversation prefill(Conversation context,String input,boolean conversational){
        return context.prefill(input,instructOnly,text->Engine.prompt(ptr,text.getBytes(UTF_8),conversational));
    }
    private Anticipation.Draft prepare(int id,Conversation context,short[] pcm,Anticipation.Ticket ticket,
                                       boolean conversational){
        check(id);
        Anticipation.Draft d=new Anticipation.Draft();
        if(!ticket.valid)throw new CancellationException();
        d.start=clock();
        d.input=new String(Engine.hear(ptr,pcm),UTF_8).trim();
        d.recognized=clock();
        if(d.input.isEmpty())return d;
        check(id);
        if(!ticket.valid)throw new CancellationException();
        d.promptStart=clock();
        d.context=prefill(context,d.input,conversational);
        d.prefetched=clock();
        return d;
    }

    private String reply(int id,Anticipation.Draft draft,Stats s,boolean conversational)throws Exception{
        ByteArrayOutputStream buf=new ByteArrayOutputStream();
        int consumed=0;
        boolean ended=false;
        StringBuilder spoken=new StringBuilder();
        Phrase split=new Phrase();
        try(Player player=new Player(id,s)){
            outer:for(int i=0;i<MAX_TOKENS;i++){
                check(id);
                long before=clock();
                byte[] part=Engine.next(ptr);
                s.textDone=clock();
                s.llmNs+=s.textDone-before;
                if(part.length==0){ended=true;break;}
                s.finalToken=s.textDone;
                if(s.count>0)s.decodeNs+=s.finalToken-before;
                if(s.count++==0)s.token=s.finalToken;
                buf.write(part);
                String next=new String(buf.toByteArray(),UTF_8);
                if(next.endsWith("\uFFFD"))continue;
                next=next.replaceAll("[*#<>\\[\\]{}｛｝]","").replace('\n','。');
                for(;consumed<next.length();consumed++){
                    String phrase=split.take(next.charAt(consumed));
                    if(phrase!=null){player.enqueue(phrase);spoken.append(phrase);}
                    if(split.done())break outer;
                }
            }
            String tail=split.finish(ended);
            if(tail!=null){player.enqueue(tail);spoken.append(tail);}
            if(s.parts==0)throw new IOException("Empty reply");
            String answer=spoken.toString();
            // Prime the next turn during playback, but only commit it after success.
            final Conversation next=draft.context.append(draft.input,answer);
            if(conversational && active(id))
                prefix.submit(()->{if(active(id))prefill(next,"",true);});
            player.finish();
            if(conversational)history=next;
            return answer;
        }
    }

    // One serial inference lane: Qwen and irodori share the three available cores.
    // The AudioTrack consumer runs independently. Four slots bound Java PCM memory.
    private final class Player implements AutoCloseable,Engine.Sink {
        final int id;
        final Stats stats;
        final ArrayBlockingQueue<short[]> pcm=new ArrayBlockingQueue<>(4);
        final short[] end=new short[0];
        final Future<?> consumer;
        volatile boolean aborted;
        AudioTrack track;
        int written,first=-1,received,expected;

        Player(int id,Stats s){
            this.id=id;
            stats=s;
            consumer=audio.submit(()->{consume();return null;});
        }
        void enqueue(String text)throws Exception{
            check(id);
            long begin=clock();
            if(stats.parts++==0){
                stats.phrase=begin;
                stats.firstLlmNs=stats.llmNs;
            }
            received=0;
            Engine.stream(ptr,text.getBytes(UTF_8),this);
            stats.ttsDone=clock();
            stats.ttsNs+=stats.ttsDone-begin;
            if(stats.parts==1)stats.full=stats.ttsDone;
            check(id);
            if(consumer.isDone())consumer.get();
            if(received<=0 || received!=expected)throw new IOException("Incomplete PCM");
        }
        @Override public boolean push(short[] block,int total){
            if(!active(id) || aborted)return false;
            if(stats.blocks++==0)stats.synth=clock();
            if(received==0)expected=total;
            if(total!=expected || block.length==0 || block.length>total-received)throw new IllegalStateException("PCM framing");
            received+=block.length;
            long queued=clock();
            try{return offer(block);}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new CancellationException();}
            finally{stats.queuedNs+=clock()-queued;}
        }
        boolean offer(short[] data)throws InterruptedException{
            while(active(id) && !aborted && !consumer.isDone()){
                if(pcm.offer(data,40,TimeUnit.MILLISECONDS))return true;
            }
            return false;
        }
        void observe(){
            if(stats.audible==0 && first>=0 && track.getPlaybackHeadPosition()>first)stats.audible=clock();
        }
        void play(short[] block)throws Exception{
            if(first<0){
                for(int i=0;i+rate/200<=block.length;i+=rate/200){
                    if(Vad.rms(block,i,rate/200)>=164){first=written+i;break;}
                }
            }
            int pos=0;
            if(written==0){
                // Prime with real samples, not zeros. The rest is written in 10 ms blocks.
                int n=track.write(block,0,Math.min(block.length,track.getBufferSizeInFrames()),
                                  AudioTrack.WRITE_NON_BLOCKING);
                if(n<0)throw new IOException("AudioTrack priming: "+n);
                pos=written=n;
                check(id);
                track.play();
                // App-side readiness only: play() returned and PCM was accepted.
                // A nonblocking prime can accept zero frames. In that case wait
                // for the first successful blocking write below.
                if(written>0)stats.playReady=clock();
                status(id,"speaking");
            }
            while(pos<block.length){
                check(id);
                if(aborted)throw new CancellationException();
                int n=track.write(block,pos,Math.min(rate/100,block.length-pos));
                if(n<=0)throw new IOException("Speaker write failed: "+n);
                pos+=n;written+=n;
                if(stats.playReady==0)stats.playReady=clock();
                observe();
            }
        }
        void consume()throws Exception{
            check(id);
            int ch=AudioFormat.CHANNEL_OUT_MONO,fmt=AudioFormat.ENCODING_PCM_16BIT;
            track=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setChannelMask(ch).setEncoding(fmt).build())
                .setBufferSizeInBytes(Math.max(rate*2*80/1000,2*AudioTrack.getMinBufferSize(rate,ch,fmt))).build();
            try{
                if(track.getSampleRate()!=rate)throw new IOException("AudioTrack sample rate mismatch");
                long emptySince=0;
                while(!aborted && active(id)){
                    short[] block=pcm.poll(written==0?30:5,TimeUnit.MILLISECONDS);
                    if(block==end)break;
                    if(block==null){
                        observe();
                        if(written>0 && track.getPlaybackHeadPosition()>=written && emptySince==0)
                            emptySince=clock();
                        continue;
                    }
                    if(emptySince!=0){stats.gap=Math.max(stats.gap,clock()-emptySince);emptySince=0;}
                    play(block);
                }
                if(aborted || !active(id))return;
                long deadline=clock()+3000000000L;
                while(track.getPlaybackHeadPosition()<written){
                    check(id);observe();
                    if(clock()>deadline)throw new IOException("AudioTrack timeout");
                    Thread.sleep(3);
                }
                observe();
                stats.underruns=track.getUnderrunCount();
                if(stats.audible==0)throw new IOException("Silent output");
            }finally{
                try{if(written>0){track.pause();track.flush();}}finally{track.release();}
            }
        }
        void finish()throws Exception{
            offer(end);
            consumer.get();
            check(id);
        }
        public void close(){
            aborted=true;
            pcm.clear();
            pcm.offer(end);
            try{consumer.get();}
            catch(InterruptedException e){Thread.currentThread().interrupt();}
            catch(CancellationException | ExecutionException ignored){}
        }
    }
}
