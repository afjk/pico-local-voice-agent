package jp.localvoice.core;

import java.util.concurrent.*;

/** A single ASR/prefill worker. It can neither synthesize nor publish a hypothesis. */
final class Anticipation {
    interface Prepare { Draft apply(short[] audio, Ticket ticket); }
    static final class Draft {
        String input;
        Conversation context;
        long start, recognized, promptStart, prefetched;
    }
    static final class Ticket {
        volatile boolean valid=true;
        final long last;
        Future<Draft> job;
        Ticket(long last){this.last=last;}
    }
    final ExecutorService lane;
    final Prepare prepare;
    private Ticket ticket;
    int discarded;
    boolean used;

    Anticipation(ExecutorService lane, Prepare prepare){
        this.lane=lane;
        this.prepare=prepare;
    }
    void cancel(){
        if(ticket!=null){
            ticket.valid=false;
            ticket.job.cancel(false);
            ticket=null;
            ++discarded;
        }
    }
    private void submit(Vad v){
        final Ticket t=new Ticket(v.last);
        final short[] snapshot=v.pcm();
        t.job=lane.submit(()->prepare.apply(snapshot,t));
        ticket=t;
    }
    boolean add(Vad v,short[] frame,long end){
        boolean done=v.add(frame,end);
        if(ticket!=null && (v.last!=ticket.last || v.voiced==0))cancel();
        // pcm() keeps only the first five silent frames, so the snapshot is stable.
        // 100–180 ms gaps were frequent inside our speech corpus. Start halfway
        // through hangover, back off after a restart, and cap wasted VR CPU work.
        int trigger=Vad.TAIL/2 + 3*discarded;
        if(!done && discarded<2 && v.quiet==trigger && v.voiced>=7 && ticket==null)submit(v);
        return done;
    }
    Draft confirm(Vad v)throws Exception{
        used=ticket!=null && ticket.last==v.last;
        if(!used){cancel();submit(v);}
        return ticket.job.get();
    }
}
