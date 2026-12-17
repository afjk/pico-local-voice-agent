package jp.localvoice.demo;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.*;
import jp.localvoice.core.VoiceAgent;

public final class Demo extends Activity implements VoiceAgent.Listener {
    private VoiceAgent agent;
    private TextView state,lines,level,modelLabel;
    private TimingView timing;
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private Button chat,bench,stop,choose;
    private static final String ROLE="あなたは隣で一緒に星を眺める案内人。日が沈んで最初の星が見える頃の、深い青が好き。友だちに話すような、穏やかな口調で。";
    private File modelDir;
    private SharedPreferences prefs;
    private boolean loading,destroyed;
    private String loadingFile,previousFile;
    private int loaded,expected,previousId,legacyId;
    private String loadNotice;
    private boolean testing;
    private boolean ready,resumed;
    private TextView line(LinearLayout layout,int size,int color){
        TextView v=new TextView(this);
        v.setTextSize(size);v.setTextColor(color);v.setGravity(Gravity.CENTER);
        v.setPadding(dp(4),dp(2),dp(4),dp(2));layout.addView(v);
        return v;
    }
    private Button action(LinearLayout controls,String s,View.OnClickListener tap){
        Button b=new Button(this);b.setText("  "+s+"  ");b.setOnClickListener(tap);
        controls.addView(b);return b;
    }
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // Keep controls outside the scrollable content for short 2D VR windows.
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xff09172b);
        root.setPadding(dp(14),dp(6),dp(14),dp(6));
        LinearLayout bar=new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(bar,new LinearLayout.LayoutParams(-1,-2));
        line(bar,16,0xff7be5c8).setText("星空ガイド   /   処理時間");
        state=line(bar,19,0xffffffff);
        state.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1f));
        state.setText("3つのモデルを読み込み中");
        level=line(bar,14,0xffb1c4dc);
        level.setMinWidth(dp(152));
        level.setText("端末内処理・合成音声");

        LinearLayout models=new LinearLayout(this);
        models.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(models,new LinearLayout.LayoutParams(-1,-2));
        modelLabel=line(models,15,0xffdfedff);
        modelLabel.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
        modelLabel.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1f));
        modelLabel.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        choose=action(models,"モデル切替",v->selectModel());

        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1f));
        LinearLayout content=new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER);
        scroll.addView(content,new ScrollView.LayoutParams(-1,-2));
        timing=new TimingView(this);
        content.addView(timing,new LinearLayout.LayoutParams(-1,-2));
        lines=line(content,16,0xffdfedff);
        lines.setMinLines(2);
        lines.setMaxLines(4);
        lines.setText("会話か音声テストを始めると、返答ごとに内訳が更新されます。");
        LinearLayout controls=new LinearLayout(this);
        controls.setGravity(Gravity.CENTER);
        root.addView(controls,new LinearLayout.LayoutParams(-1,-2));
        chat=action(controls,"会話開始",v->talk());
        bench=action(controls,"音声テスト",v->sample());
        stop=action(controls,"停止",v->halt());
        setContentView(root);
        modelDir=getExternalFilesDir(null);
        prefs=getSharedPreferences("local-model",MODE_PRIVATE);
        legacyId=prefs.getInt("legacy-id",0);
        String last=ModelFiles.startup(modelDir,prefs.getString("active-file",ModelFiles.LEGACY));
        if(!ModelFiles.LEGACY.equals(last)&&ModelFiles.exists(modelDir,ModelFiles.LEGACY))
            previousFile=ModelFiles.LEGACY;
        int id=ModelFiles.LEGACY.equals(last)?0:
            ModelFiles.named(ModelFiles.SMALL).equals(last)?ModelFiles.SMALL:ModelFiles.LARGE;
        load(last,id);
    }
    private void controls(boolean busy){
        chat.setEnabled(ready&&!busy);bench.setEnabled(ready&&!busy);stop.setEnabled(busy);
        choose.setEnabled(!loading&&!busy);
    }
    private void selectModel(){
        if(loading)return;
        int[] ids={ModelFiles.SMALL,ModelFiles.LARGE};
        String[] options=new String[ids.length];
        for(int i=0;i<ids.length;i++){
            int id=ids[i];
            options[i]=ModelFiles.label(id)+(ready&&loaded==id?"（使用中）":
                ModelFiles.resolve(modelDir,id,legacyId)==null?"（未配置）":"");
        }
        new AlertDialog.Builder(this).setTitle("会話モデルを選択").setItems(options,(dlg,index)->{
            int id=ids[index];
            if(ready&&id==loaded)return;
            String file=ModelFiles.resolve(modelDir,id,legacyId);
            if(file==null){
                new AlertDialog.Builder(this).setTitle("モデルファイルがありません")
                    .setMessage(ModelFiles.named(id)+" をこのアプリのモデルフォルダに配置してください。")
                    .setPositiveButton("閉じる",null).show();
                return;
            }
            previousFile=ready?loadingFile:null;
            previousId=ready?loaded:0;
            loadNotice=null;
            load(file,id);
        }).setNegativeButton("閉じる",null).show();
    }
    private void load(String file,int id){
        loading=true;ready=false;loaded=0;testing=false;
        loadingFile=file;expected=id;
        modelLabel.setText("使用モデル：読み込み中"+(id==0?"":"（"+ModelFiles.label(id)+"）"));
        state.setText("モデルを読み込み中");
        lines.setText("読み込みが終わるまでお待ちください。");
        timing.reset();
        controls(false);
        VoiceAgent old=agent;
        agent=null;
        Runnable start=()->{
            if(destroyed)return;
            if(modelDir==null){onError("モデルフォルダを開けません。");return;}
            agent=new VoiceAgent(this,ROLE);
            agent.initialize(modelDir,file);
        };
        // Only one native engine may hold models in memory at a time.
        if(old==null)start.run();else old.close(start);
    }
    private void loadFailed(String msg){
        if(previousFile!=null&&!previousFile.equals(loadingFile)){
            String file=previousFile;
            int id=previousId;
            previousFile=null;previousId=0;
            loadNotice="切り替えに失敗したため、前のモデルに戻しました。";
            load(file,id);
            return;
        }
        VoiceAgent failed=agent;
        agent=null;
        if(failed!=null){
            // Keep switching disabled until the failed engine has released its memory.
            failed.close(()->{if(!destroyed){loading=false;controls(false);}});
        }else loading=false;
        ready=false;loaded=0;loadNotice=null;
        modelLabel.setText("使用モデル：なし");
        state.setText("モデルを読み込めません");
        lines.setText(msg);
        controls(false);
    }
    private void talk(){
        if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},1);
            return;
        }
        if(!resumed)return;
        testing=false;controls(true);agent.start();
    }
    @Override public void onRequestPermissionsResult(int id,String[] p,int[] g){
        super.onRequestPermissionsResult(id,p,g);
        if(id==1)state.setText("マイクの許可後、会話開始を押してください");
    }
    // Optional local input. Never open the microphone for a file test.
    private void sample(){
        if(!resumed)return;
        File file=new File(getExternalFilesDir(null),"test.pcm");
        long length=file.length();
        if(length<640 || length>320000 || length%2!=0){
            onError("test.pcm を配置してください（16 kHz、モノラル、16 bit、20 ms〜10 秒）");
            return;
        }
        try(DataInputStream data=new DataInputStream(new FileInputStream(file))){
            byte[] bytes=new byte[(int)length];
            data.readFully(bytes);
            short[] pcm=new short[bytes.length/2];
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm);
            testing=true;
            controls(true);
            agent.test(pcm);
        }catch(IOException e){onError("test.pcm を読み込めません");}
    }
    private void halt(){
        testing=false;if(agent!=null)agent.stop();controls(false);
        level.setText("端末内処理・合成音声");
        if(ready)state.setText("停止中");
    }
    @Override protected void onResume(){super.onResume();resumed=true;}
    @Override protected void onPause(){resumed=false;halt();super.onPause();}
    @Override protected void onDestroy(){
        destroyed=true;if(agent!=null)agent.close();super.onDestroy();
    }
    @Override public void onReady(long ms){
        loaded=agent.loadedModel();
        if(ModelFiles.LEGACY.equals(loadingFile)){
            legacyId=loaded;
            prefs.edit().putInt("legacy-id",legacyId).apply();
        }
        if(expected!=0&&loaded!=expected){
            loadFailed("選んだモデルとファイルの中身が一致しません。");
            return;
        }
        prefs.edit().putString("active-file",loadingFile).apply();
        previousFile=null;previousId=0;
        loading=false;ready=true;
        controls(false);
        modelLabel.setText("使用モデル："+ModelFiles.label(loaded));
        state.setText("会話を始められます");
        lines.setText(loadNotice!=null?loadNotice:"会話か音声テストを始めると、返答ごとに内訳が更新されます。");
        loadNotice=null;
        timing.ready(ms);
    }
    @Override public void onState(String s){
        if(!s.equals("listening"))level.setText("端末内処理・合成音声");
        switch(s){
            case "listening":state.setText("お話しください   •   マイク ON");break;
            case "inputTooLong":lines.setText("少し短く区切って、もう一度話してください。");break;
            case "sample":state.setText("音声テスト");break;
            case "recognizing":state.setText("聞き取り中");break;
            case "thinking":state.setText("考えています");break;
            case "speaking":state.setText("お答えします");break;
        }
    }
    @Override public void onLevel(int rms){
        level.setText("マイク入力  "+Math.round(20*Math.log10(Math.max(1,rms)/32768.0))+" dBFS");
    }
    @Override public void onResult(VoiceAgent.Result r){
        lines.setText("あなた　"+r.transcript+"\nガイド　"+r.reply);
        timing.completed(r);
        if(testing){
            testing=false;controls(false);state.setText("テスト完了");
        }
    }
    @Override public void onError(String msg){
        if(loading){loadFailed(msg);return;}
        testing=false;
        state.setText("音声を開始できません");
        lines.setText(msg);controls(false);
    }
}
