package jp.localvoice.core;

import java.util.Arrays;
import java.util.function.Predicate;

/** Immutable so a speculative ASR result cannot evict a completed exchange. */
final class Conversation {
    private static final int KEEP=3;
    private static final String USER="<|im_start|>user\n";
    private static final String END="<|im_end|>\n";
    private static final String ASSISTANT="<|im_start|>assistant\n";
    private static final String NO_THINK="<think>\n\n</think>\n\n";
    private final String system;
    private final String[] turns;

    Conversation(String role){
        if(role==null || role.length()>128)throw new IllegalArgumentException("role: 128 characters max");
        system="<|im_start|>system\n"+plain(role)+"\n"
              +"自然な日本語の話し言葉で、一、二文。全部で30字くらいまで。"
              +"質問にはまず答えて。雑談では相手の言葉を一つ拾って、自分の感想も添えて。"
              +"訂正や話題の変化に合わせて。毎回同じ相づちや質問を繰り返さないで。"
              +"知らないことは作らず、必要な時だけ聞き返して。"+END;
        turns=new String[0];
    }
    private Conversation(String system,String[] turns){
        this.system=system;
        this.turns=turns;
    }
    // llama_tokenize parses special tokens. Only the template may introduce them.
    private static String plain(String text){return text.replace('<','＜');}
    private static String request(String input){return USER+plain(input)+END+ASSISTANT;}

    Conversation append(String input,String reply){
        int keep=Math.min(turns.length,KEEP-1);
        String[] next=new String[keep+1];
        System.arraycopy(turns,turns.length-keep,next,0,keep);
        next[keep]=request(input)+plain(reply)+END;
        return new Conversation(system,next);
    }

    // An empty input warms just the prefix, up to the next user message.
    // A rejected prompt has not changed the native KV cache. Retry with one
    // fewer complete exchange, keeping the role and current utterance intact.
    Conversation prefill(String input,boolean instructOnly,Predicate<String> submit){
        String suffix=input.isEmpty()?USER:request(input)+(instructOnly?"":NO_THINK);
        for(int first=0;first<=turns.length;first++){
            StringBuilder text=new StringBuilder(system);
            for(int i=first;i<turns.length;i++)text.append(turns[i]);
            if(submit.test(text.append(suffix).toString()))
                return first==0?this:new Conversation(system,Arrays.copyOfRange(turns,first,turns.length));
        }
        if(input.isEmpty())throw new IllegalArgumentException("Role exceeds Qwen prompt budget");
        return null; // Even the current utterance alone was too long. Never clip a question.
    }
}
