package jp.localvoice.demo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;
import jp.localvoice.core.VoiceAgent;

/** Only a numeric snapshot of the last completed turn. No audio, transcript or history. */
final class TimingView extends View {
    private static final int INK=0xfff3f7ff, SUB=0xffb1c4dc, MINT=0xff7be5c8, GOLD=0xffffd17a;
    private static final int[] COLORS={0xff86b8ff,0xffb8a4ff,0xff5cdecc,0xffffbc71,0xfff58ea8,0xffa8d773};
    private static final String[] LABELS={"発話終了判定","認識の残り","LLMの残り","音声生成","出力準備","再生から有音"};
    private static final String[] DETAIL={"無音待ち","認識完了まで","最初の文節まで","初PCMまで","再生可能まで","再生位置で検出"};
    private static final int W=972,H=320;
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Typeface MEDIUM=Typeface.create("sans-serif-medium",Typeface.NORMAL);
    private long init=-1;
    private int turns,dominant=-1;
    private long first=-1;
    private final long[] spans={-1,-1,-1,-1,-1,-1};
    private long asr=-1,overlap=-1,output=-1;
    private long phrase=-1,llmComplete=-1,llmWork=-1,pcm=-1,ttsComplete=-1,ttsWork=-1;
    private boolean anticipated;

    TimingView(Context c){super(c);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);describe();}
    void reset(){
        init=first=asr=overlap=output=phrase=llmComplete=llmWork=pcm=ttsComplete=ttsWork=-1;
        turns=0;dominant=-1;anticipated=false;
        java.util.Arrays.fill(spans,-1);
        describe();invalidate();
    }
    void ready(long ms){init=ms;describe();invalidate();}
    void completed(VoiceAgent.Result r){
        turns++;first=r.firstAudioMs;
        spans[0]=r.endpointMs;spans[1]=r.asrTailMs;spans[2]=r.llmTailMs;
        spans[3]=r.firstSynthesisMs;spans[4]=r.playReadyMs;spans[5]=r.toVoiceMs;
        dominant=0;
        for(int i=1;i<spans.length;i++)if(spans[i]>spans[dominant])dominant=i;
        asr=r.asrMs;overlap=r.overlapMs;output=r.outputMs;anticipated=r.anticipated;
        phrase=r.firstPhraseMs;llmComplete=r.llmElapsedMs;llmWork=r.llmWorkMs;
        pcm=r.firstSynthesisMs;ttsComplete=r.ttsElapsedMs;ttsWork=r.ttsWorkMs;
        describe();invalidate();
    }
    private static String ms(long v){return v<0?"—":v+" ms";}
    private String longest(){return dominant<0?"—":LABELS[dominant]+"  "+ms(spans[dominant]);}
    private void describe(){
        StringBuilder b=new StringBuilder("モデル初期化 ").append(ms(init)).append("。直前の応答 ").append(turns)
                .append("。発話終了から第一声、アプリ計測 ").append(ms(first)).append("。最長区間 ").append(longest());
        for(int i=0;i<6;i++)b.append("。").append(LABELS[i]).append(" ").append(ms(spans[i]));
        b.append("。音声認識 ").append(ms(asr)).append("。LLM 最初の文節 ").append(ms(phrase))
                .append(" 全体 ").append(ms(llmComplete)).append(" 処理計 ").append(ms(llmWork))
                .append("。音声生成 初PCM ").append(ms(pcm)).append(" 全体 ").append(ms(ttsComplete))
                .append(" 処理計 ").append(ms(ttsWork)).append("。初PCMから有音 ").append(ms(output))
                .append("。先行と並行処理を含むため各処理は合算不可。実際の出音は未計測。");
        setContentDescription(b);
    }
    @Override protected void onMeasure(int width,int height){
        int w=MeasureSpec.getSize(width);
        setMeasuredDimension(w,resolveSize(Math.round(w*(float)H/W),height));
    }
    private void text(Canvas c,String value,float x,float y,int size,int color,Paint.Align align,boolean bold){
        pen.setTextSize(size);pen.setColor(color);
        pen.setTypeface(bold?MEDIUM:Typeface.DEFAULT);pen.setTextAlign(align);
        c.drawText(value,x,y,pen);
    }
    private void left(Canvas c,String s,int x,int y,int size,int color){text(c,s,x,y,size,color,Paint.Align.LEFT,false);}
    private void right(Canvas c,String s,int x,int y,int size,int color){text(c,s,x,y,size,color,Paint.Align.RIGHT,true);}
    private void line(Canvas c,int y){pen.setColor(0xff34475f);c.drawRect(22,y,W-22,y+1,pen);}
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);c.save();c.scale(getWidth()/(float)W,getWidth()/(float)W);
        pen.setColor(0xff13253e);c.drawRoundRect(0,0,W,H,15,15,pen);
        left(c,turns==0?"応答待ち":"直前の応答  "+turns,23,31,16,SUB);
        left(c,"発話終了 → 第一声",155,32,19,INK);
        text(c,ms(first),337,35,29,MINT,Paint.Align.LEFT,true);
        left(c,"アプリ計測",497,31,15,SUB);
        right(c,"最長区間    "+longest(),948,32,19,GOLD);

        // The bar contains only disjoint wall-time intervals, not overlapping work totals.
        pen.setColor(0xff34475f);c.drawRect(24,51,948,64,pen);
        float x=24;
        for(int i=0;i<6;i++){
            if(first>0 && spans[i]>0){
                float end=x+924f*spans[i]/first;
                pen.setColor(COLORS[i]);c.drawRect(x,51,end,64,pen);x=end;
            }
            int center=101+154*i;
            text(c,LABELS[i],center,90,17,COLORS[i],Paint.Align.CENTER,true);
            text(c,DETAIL[i],center,110,14,SUB,Paint.Align.CENTER,false);
            text(c,ms(spans[i]),center,136,dominant==i?23:20,dominant==i?GOLD:INK,Paint.Align.CENTER,true);
        }
        line(c,150);
        left(c,"処理別の実測",24,176,17,INK);
        right(c,"先頭まで",330,176,15,SUB);right(c,"全体の経過",464,176,15,SUB);right(c,"処理計",592,176,15,SUB);
        left(c,"LLM  ·  最初の文節",24,208,17,INK);
        right(c,ms(phrase),330,208,19,INK);right(c,ms(llmComplete),464,208,19,INK);right(c,ms(llmWork),592,208,19,MINT);
        left(c,"音声生成  ·  初PCM",24,240,17,INK);
        right(c,ms(pcm),330,240,19,INK);right(c,ms(ttsComplete),464,240,19,INK);right(c,ms(ttsWork),592,240,19,MINT);
        left(c,"全体は待ち時間を含み、処理計は各モデルの実行時間です。",24,268,15,SUB);

        pen.setColor(0xff34475f);c.drawRect(618,167,619,269,pen);
        left(c,"モデル初期化",642,178,17,SUB);right(c,ms(init),948,178,18,INK);
        left(c,"音声認識  ·  全体",642,208,17,SUB);right(c,ms(asr),948,208,18,INK);
        left(c,"判定待ちと重なった処理",642,238,16,SUB);
        right(c,turns==0?"—":anticipated?ms(overlap):"先行なし",948,238,17,INK);
        left(c,"初PCM → 有音",642,268,17,SUB);right(c,ms(output),948,268,18,INK);
        line(c,281);
        left(c,"先行・並行処理があるため、各処理の時間は合算できません。",24,306,15,SUB);
        right(c,"第一声は再生位置で判定。実際の出音は未計測です。",948,306,15,SUB);
        c.restore();
    }
}
