package jp.localvoice.core;

/** Only commit completed punctuation. Never guess a word boundary inside Japanese text. */
final class Phrase {
    private final StringBuilder pending=new StringBuilder();
    private int closing, sentences;
    private boolean done;

    boolean done(){return done;}
    String take(char c){
        if(done)return null;
        pending.append(c);
        if("「『（【〈《“".indexOf(c)>=0)closing++;
        if("」』）】〉》”".indexOf(c)>=0 && closing>0)closing--;
        if(closing>0)return null;
        boolean end="。？！!?".indexOf(c)>=0;
        // A comma between digits is not a break. Japanese commas are useful
        // for starting a longer sentence without cutting words at particles.
        boolean pause=c=='、' && pending.length()>=6;
        if(!end && !pause)return null;
        String part=flush();
        if(end && part!=null && (++sentences>=2 || part.length()>=10))done=true;
        return part;
    }
    String flush(){
        String part=pending.toString().trim();
        pending.setLength(0);
        for(int i=0;i<part.length();i++)
            if(Character.isLetterOrDigit(part.charAt(i)))return part;
        return null;
    }
}
