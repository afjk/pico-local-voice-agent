package jp.localvoice.core;

/** Only commit completed punctuation. Never guess a word boundary inside Japanese text. */
final class Phrase {
    private final StringBuilder pending=new StringBuilder();
    private int closing, sentences, length;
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
        // Stream the first sentence early. Hold the optional follow-up until
        // it ends so hitting the generation cap cannot leave a dangling clause.
        boolean pause=sentences==0 && c=='、' && pending.length()>=6;
        if(!end && !pause)return null;
        String part=flush();
        if(part!=null){
            length+=part.length();
            if(end && (++sentences>=2 || length>=24))done=true;
        }
        return part;
    }
    String finish(boolean endOfGeneration){
        if(!endOfGeneration && sentences>0)return null;
        return flush();
    }
    private String flush(){
        String part=pending.toString().trim();
        pending.setLength(0);
        for(int i=0;i<part.length();i++)
            if(Character.isLetterOrDigit(part.charAt(i)))return part;
        return null;
    }
}
