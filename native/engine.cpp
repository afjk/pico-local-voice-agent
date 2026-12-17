// Each subsystem has one owner. A completed prefix future hands Qwen to the decoder.
#include <jni.h>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <fstream>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>
#include "llama.h"
#include "onnxruntime_cxx_api.h"
#include "synthesizer.h"

namespace {
using namespace std;
using Values = vector<Ort::Value>;
struct Speech {
    Ort::Env env{ORT_LOGGING_LEVEL_ERROR, "haas"};
    Ort::MemoryInfo cpu = Ort::MemoryInfo::CreateCpu(OrtArenaAllocator, OrtMemTypeDefault);
    Ort::Session enc{nullptr}, pred{nullptr}, joint{nullptr};
    vector<string> vocab;
    explicit Speech(const string& dir) {
        Ort::SessionOptions opt;
        opt.SetIntraOpNumThreads(3);
        opt.AddConfigEntry("session.intra_op.allow_spinning", "0");
        opt.SetGraphOptimizationLevel(GraphOptimizationLevel::ORT_ENABLE_ALL);
        enc = Ort::Session(env, (dir+"/encoder.onnx").c_str(), opt);
        opt.SetIntraOpNumThreads(1);
        pred = Ort::Session(env, (dir+"/predict.onnx").c_str(), opt);
        joint = Ort::Session(env, (dir+"/joint.onnx").c_str(), opt);
        ifstream in(dir+"/vocab.txt");
        string s;
        while (getline(in,s)) vocab.push_back(s);
        if (vocab.size()!=3072) throw runtime_error("Haas vocabulary missing");
    }
    template<class T> Ort::Value tensor(T* data, initializer_list<int64_t> dims) {
        size_t size=1;
        for(auto x:dims) size*=x;
        return Ort::Value::CreateTensor<T>(cpu,data,size,dims.begin(),dims.size());
    }
    static Values run(Ort::Session& session, initializer_list<const char*> names,
                      Ort::Value* inputs, initializer_list<const char*> outputs) {
        return session.Run(Ort::RunOptions{nullptr}, names.begin(),inputs,names.size(),
                           outputs.begin(),outputs.size());
    }
    string hear(const vector<short>& pcm) {
        int64_t n = pcm.size();
        if (n<480 || n>16000*20) throw runtime_error("Invalid PCM duration");
        vector<float> wave((n/2560+1)*2560-1,0);
        for(int i=0;i<n;i++) wave[i]=pcm[i]/32768.f;
        Ort::Value input[]={tensor(wave.data(),{1,(int64_t)wave.size()}),tensor(&n,{1})};
        auto audio=run(enc,{"wave","samples"},input,{"audio"});
        const int frames=(n/160+7)/8;
        if (audio[0].GetTensorTypeAndShapeInfo().GetElementCount() < frames*640u)
            throw runtime_error("Haas encoder output shape");
        float* frame=audio[0].GetTensorMutableData<float>();
        vector<float> hist(2*960*3), mem(2*5*64*64);
        Values state;
        auto predict=[&](int64_t token){
            Ort::Value in[]={tensor(&token,{1}),
                state.empty()?tensor(hist.data(),{2,1,960,3}):std::move(state[1]),
                state.empty()?tensor(mem.data(),{2,1,5,64,64}):std::move(state[2])};
            state=run(pred,{"token","hist","mem"},in,{"pred","h","c"});
        };
        predict(3072);
        string text;
        int count=0;
        for (int t=0;t<frames && text.size()<1024;) {
            Ort::Value in[]={tensor(frame+t*640,{1,640}),
                             tensor(state[0].GetTensorMutableData<float>(),{1,640})};
            auto result=run(joint,{"audio","pred"},in,{"id_dt"});
            const auto* p=result[0].GetTensorData<int64_t>();
            int tok=p[0], dt=p[1];
            if(tok!=3072) {
                if(tok>=1 && tok<=256) text+=char(tok-1);
                else text+=vocab.at(tok);
                ++count;
                predict(tok);
            }
            if(tok==3072 || count>=10) dt=max(1,dt);
            if(dt) count=0;
            t+=dt;
        }
        return text;
    }
};

struct Llm {
    unique_ptr<llama_model,decltype(&llama_model_free)> model{nullptr,llama_model_free};
    unique_ptr<llama_context,decltype(&llama_free)> ctx{nullptr,llama_free};
    unique_ptr<llama_batch_ext,decltype(&llama_batch_ext_free)> batch{nullptr,llama_batch_ext_free};
    using Sampler = unique_ptr<llama_sampler,decltype(&llama_sampler_free)>;
    Sampler greedy{nullptr,llama_sampler_free}, chat{nullptr,llama_sampler_free};
    bool conversational=false;
    const llama_vocab* vocab;
    vector<llama_token> history;
    llama_token last=LLAMA_TOKEN_NULL;
    explicit Llm(const string& path) {
        static once_flag init;
        call_once(init,[]{llama_backend_init();});
        auto mp=llama_model_default_params();
        mp.n_gpu_layers=0;
        model.reset(llama_model_load_from_file(path.c_str(),mp));
        if(!model) throw runtime_error("Qwen GGUF load failed");
        vocab=llama_model_get_vocab(model.get());
        auto cp=llama_context_default_params();
        cp.n_ctx=512; cp.n_batch=512; cp.n_threads=3; cp.n_threads_batch=3;
        ctx.reset(llama_init_from_model(model.get(),cp));
        if(!ctx) throw runtime_error("Qwen context allocation failed");
        batch.reset(llama_batch_ext_init(ctx.get()));
        greedy.reset(llama_sampler_init_greedy());
        chat.reset(llama_sampler_chain_init(llama_sampler_chain_default_params()));
        if(!batch || !greedy || !chat) throw runtime_error("Qwen batch or sampler allocation failed");
        // Both pinned Qwen models use the non-thinking sampling settings.
        // The chain owns its stages. Only the live path advances its RNG.
        llama_sampler_chain_add(chat.get(),llama_sampler_init_top_k(20));
        llama_sampler_chain_add(chat.get(),llama_sampler_init_temp(0.7f));
        llama_sampler_chain_add(chat.get(),llama_sampler_init_top_p(0.8f,1));
        llama_sampler_chain_add(chat.get(),llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }
    bool instruct_only() const {
        // The 1.7B template has a thinking switch. Instruct-2507 has none.
        const char* tmpl=llama_model_chat_template(model.get(),nullptr);
        if(tmpl && *tmpl) return std::strstr(tmpl,"enable_thinking")==nullptr;
        // For a missing template, distinguish the two pinned GGUF architectures.
        return llama_model_n_layer(model.get())==36 && llama_model_n_embd(model.get())==2560;
    }
    int variant() const {
        char architecture[32]={};
        if(llama_model_meta_val_str(model.get(),"general.architecture",architecture,sizeof(architecture))<0
            || std::strcmp(architecture,"qwen3")!=0) return 0;
        const auto layers=llama_model_n_layer(model.get()), width=llama_model_n_embd(model.get());
        if(layers==28 && width==2048) return 17;
        if(layers==36 && width==2560 && instruct_only()) return 40;
        return 0;
    }
    void eval(const llama_token* tokens, int count) {
        auto *b=batch.get();
        llama_batch_ext_clear(b);
        for(int i=0;i<count;i++) {
            int k=llama_batch_ext_add_token(b,0,tokens[i]);
            if(k<0) throw runtime_error("Qwen batch exceeded");
            const llama_pos pos=history.size()+i; llama_batch_ext_set_pos(b,k,&pos);
        }
        llama_batch_ext_set_output_logits(b,count-1,true);
        if(llama_process(ctx.get(),LLAMA_PROCESS_TYPE_DECODE,b))
            throw runtime_error("Qwen decode failed");
        history.insert(history.end(),tokens,tokens+count);
    }
    bool prompt(const string& s,bool live) {
        vector<llama_token> t(440);
        int n=llama_tokenize(vocab,s.data(),s.size(),t.data(),t.size(),true,true);
        // A negative required size is recoverable. Let Java remove a complete
        // exchange and retry before touching any speculative or cached state.
        if(n<0 && n!=INT32_MIN) return false;
        if(n<=0) throw runtime_error("Qwen tokenization failed");
        int reuse=0;
        while(reuse<n-1 && reuse<(int)history.size() && t[reuse]==history[reuse]) ++reuse;
        if(!llama_memory_seq_rm(llama_get_memory(ctx.get()),0,reuse,-1)){
            llama_memory_clear(llama_get_memory(ctx.get()),true); reuse=0;
        }
        history.resize(reuse);
        eval(t.data()+reuse,n-reuse);
        last=LLAMA_TOKEN_NULL;
        conversational=live;
        return true;
    }
    string next() {
        if(last!=LLAMA_TOKEN_NULL) eval(&last,1);
        last=llama_sampler_sample(conversational?chat.get():greedy.get(),ctx.get(),-1);
        if(llama_vocab_is_eog(vocab,last)) return "";
        char buf[512];
        int n=llama_token_to_piece(vocab,last,buf,sizeof(buf),0,false);
        if(n<0) throw runtime_error("Token too long");
        return string(buf,n);
    }
};

struct Engine {
    Speech asr;
    Llm llm;
    irodori::Kernels kernels;
    irodori::Gguf model;
    irodori::Synthesizer tts;
    irodori::Voice voice;
    explicit Engine(const string& dir,const string& llmPath) : asr(dir),llm(llmPath),
        kernels(irodori::select_kernels(irodori::Precision::Int8)),
        model(dir+"/irodori.gguf"),tts(model,kernels),voice{} {}
    void stream(const string& text, const irodori::Synthesizer::Stream& sink) {
        irodori::Request r;
        r.text=text; r.seed=3; r.length.speed=1.12;
        tts.synthesize(r,voice,sink);
    }
};
string bytes(JNIEnv* e,jbyteArray a){
    string s(e->GetArrayLength(a),'\0');
    e->GetByteArrayRegion(a,0,s.size(),(jbyte*)s.data());
    return s;
}
jbyteArray utf(JNIEnv* e,const string& s){
    auto b=e->NewByteArray(s.size());
    if(b) e->SetByteArrayRegion(b,0,s.size(),(const jbyte*)s.data());
    return b;
}
void error(JNIEnv* e,const exception& x){
    e->ThrowNew(e->FindClass("java/lang/IllegalStateException"),x.what());
}
}
#define API(NAME) JNICALL Java_jp_localvoice_core_Engine_##NAME
extern "C" JNIEXPORT jlong API(load)(JNIEnv* e,jclass,jbyteArray dir,jbyteArray modelPath) {
    try {
        static std::once_flag init;
        std::call_once(init,[]{irodori::set_threads(3);});
        return reinterpret_cast<jlong>(new Engine(bytes(e,dir),bytes(e,modelPath)));
    } catch(const std::exception& x){error(e,x);return 0;}
}
extern "C" JNIEXPORT jint API(sampleRate)(JNIEnv*,jclass,jlong p){
    return reinterpret_cast<Engine*>(p)->tts.sample_rate();
}
extern "C" JNIEXPORT void API(release)(JNIEnv*,jclass,jlong p){delete reinterpret_cast<Engine*>(p);}
extern "C" JNIEXPORT jbyteArray API(hear)(JNIEnv* e,jclass,jlong p,jshortArray audio) {
    try {
        std::vector<short> x(e->GetArrayLength(audio));
        e->GetShortArrayRegion(audio,0,x.size(),x.data());
        return utf(e,reinterpret_cast<Engine*>(p)->asr.hear(x));
    } catch(const std::exception& x){error(e,x);return nullptr;}
}
extern "C" JNIEXPORT jboolean API(instructOnly)(JNIEnv*,jclass,jlong p){
    return reinterpret_cast<Engine*>(p)->llm.instruct_only();
}
extern "C" JNIEXPORT jint API(modelVariant)(JNIEnv*,jclass,jlong p){
    return reinterpret_cast<Engine*>(p)->llm.variant();
}
extern "C" JNIEXPORT jboolean API(prompt)(JNIEnv* e,jclass,jlong p,jbyteArray text,jboolean live) {
    try {return reinterpret_cast<Engine*>(p)->llm.prompt(bytes(e,text),live==JNI_TRUE);}
    catch(const std::exception& x){error(e,x);return JNI_FALSE;}
}
extern "C" JNIEXPORT jbyteArray API(next)(JNIEnv* e,jclass,jlong p){
    try {return utf(e,reinterpret_cast<Engine*>(p)->llm.next());}
    catch(const std::exception& x){error(e,x);return nullptr;}
}
extern "C" JNIEXPORT void API(stream)(JNIEnv* e,jclass,jlong p,jbyteArray text,jobject sink){
    try {
        jclass cls=e->GetObjectClass(sink);
        jmethodID push=e->GetMethodID(cls,"push","([SI)Z");
        if(!push) return;
        std::vector<short> pcm;
        reinterpret_cast<Engine*>(p)->stream(bytes(e,text),[&](const float* data,int64_t n,int64_t total) {
            pcm.resize(n);
            for(int64_t i=0;i<n;++i) pcm[i]=(short)lroundf(std::clamp(data[i],-1.f,1.f)*32767);
            jshortArray a=e->NewShortArray(n);
            if(!a) return false;
            e->SetShortArrayRegion(a,0,n,pcm.data());
            jboolean keep=e->CallBooleanMethod(sink,push,a,(jint)total);
            e->DeleteLocalRef(a);
            return !e->ExceptionCheck() && keep==JNI_TRUE;
        });
    } catch(const std::exception& x){if(!e->ExceptionCheck())error(e,x);}
}
