package jp.localvoice.demo;

import java.io.File;

final class ModelFiles {
    static final int SMALL=17, LARGE=40;
    static final String LEGACY="qwen.gguf";
    private ModelFiles(){}
    static String named(int id){
        if(id==SMALL)return "qwen-1.7b.gguf";
        if(id==LARGE)return "qwen-4b.gguf";
        throw new IllegalArgumentException("Unknown model id");
    }
    static String label(int id){
        if(id==SMALL)return "Qwen3-1.7B";
        if(id==LARGE)return "Qwen3-4B-Instruct-2507";
        return "その他のモデル";
    }
    static boolean exists(File dir,String filename){
        if(dir==null || filename==null)return false;
        File file=new File(dir,filename);
        return file.isFile() && file.length()>0;
    }
    static String resolve(File dir,int id,int legacyId){
        String filename=named(id);
        if(exists(dir,filename))return filename;
        return legacyId==id && exists(dir,LEGACY)?LEGACY:null;
    }
    static String startup(File dir,String previous){
        if(allowed(previous)&&exists(dir,previous))return previous;
        if(exists(dir,LEGACY))return LEGACY;
        if(exists(dir,named(SMALL)))return named(SMALL);
        if(exists(dir,named(LARGE)))return named(LARGE);
        return LEGACY;
    }
    static boolean allowed(String filename){
        return LEGACY.equals(filename)||named(SMALL).equals(filename)||named(LARGE).equals(filename);
    }
}
