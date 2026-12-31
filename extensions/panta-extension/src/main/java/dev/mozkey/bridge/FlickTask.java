// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import dev.mozkey.bridge.QwertyCorrection.Language;
import dev.mozkey.bridge.QwertyCorrection.Match;
import java.util.*;

/** One cancellable draft. No editor, service, view, coordinates or surrounding text. */
final class FlickTask implements Runnable {
    private static final Set<String> EXTRA_JA=new HashSet<>(Arrays.asList(FlickWords.KANA.split(" ")));
    private static final Set<String> EXTRA_EN=new HashSet<>(Arrays.asList(FlickWords.LATIN.split(" ")));
    final Language language;
    final String raw,input,mode;
    final int[] hints;
    final boolean ja,regional,lite,deep,neural,number,touch,capable;
    final long generation=QwertyLearning.generation();
    final int access;
    final FlickHistory index;
    final QwertyCorrection model;
    final JapaneseTail weakSplit;
    final Object archiveId=new Object();
    private volatile boolean stopped;
    private final int config;

    private static int config(Context ime,boolean capable) {
        Map<String,?> prefs=Settings.prefs(ime).getAll();
        boolean strong=on(prefs,Settings.FLICK_STRONG);
        Object size=prefs.get(Settings.FLICK_SIZE);
        boolean auto=size==null || "auto".equals(size);
        return (!strong || "lite".equals(size)?1:strong && ("deep".equals(size) || auto && capable)?2:0) |
                (on(prefs,Settings.FLICK_NET)?4:0) | (on(prefs,Settings.FLICK_TOUCH)?8:0) |
                (on(prefs,Settings.FLICK_NUMBERS)?16:0) |
                (RegionalJapanese.OFF.equals(prefs.get(Settings.FLICK_DIALECT))?0:32);
    }
    private static boolean on(Map<String,?> prefs,String name) {
        Object v=prefs.get(name);
        return v==null || Boolean.parseBoolean(v.toString());
    }

    FlickTask(Context ime,Language language,String raw,String input,String mode,FlickEvidence evidence,
              FlickHistory index,boolean capable,JapaneseTail weakSplit,QwertyCorrection model) {
        this.model=model;
        this.language=language;this.ja=language==Language.JAPANESE;
        this.weakSplit=weakSplit;
        this.raw=raw;this.input=input;this.mode=mode;this.index=index;this.capable=capable;
        config=config(ime,capable);
        lite=(config&1)!=0;deep=(config&2)!=0;neural=(config&4)!=0;
        touch=(config&8)!=0;number=KeyErrors.hasNumber(input);regional=ja && (config&32)!=0;
        hints=touch?evidence.snapshot(raw):null;
        access=QwertyLearning.access(ime,true);
    }

    void cancel(){stopped=true;}
    boolean cancelled(){return stopped || generation!=QwertyLearning.generation();}
    boolean valid(Context ime,String current){
        return !cancelled() && mode.equals(current) && config==config(ime,capable) &&
               access==QwertyLearning.access(ime,true);
    }

    static boolean protectedInput(QwertyCorrection model,boolean ja,String word,boolean dialect){
        if(!ja)return model.englishWord(word) || EXTRA_EN.contains(word);
        return model.knownReading(word) || EXTRA_JA.contains(word) || model.protectedForm(word) ||
                dialect && (model.regional.exact(word) || DialectTail.exact(model,word)
                        && FlickKeys.listedVariant(model.regional,word)==null);
    }

    // Only a repeated explicit choice or a single, unambiguous duplicate or
    // transposition in a common word is eligible for immediate preselection.
    Match fast(QwertyCorrection model) {
        boolean unusual=number || model.regional.exact(raw) || index!=null && QwertyLearning.archivedFlick();
        if(index!=null){
            PersonalLexicon.Row explicit=index.decision(raw);
            if(explicit!=null){
                if(explicit.value.isEmpty())return null;
                String fixed=FlickKeys.casing(input,explicit.value);
                boolean local=ja && (model.regional.exact(fixed) || DialectTail.exact(model,fixed));
                if(!regional && local && !model.knownReading(fixed))return null;
                return new Match(fixed,!number && explicit.count>=2 && !local &&
                        (!ja || !model.regional.exact(raw) && !DialectTail.exact(model,raw)));
            }
            if(index.exact(raw))return null;
        }
        if(unusual)return null;
        return immediate(model,ja,raw,input);
    }

    static Match immediate(QwertyCorrection model,boolean ja,String raw,String input) {
        if(raw.length()<5 || KeyErrors.hasNumber(raw) || ja && (model.regional.exact(raw)
                || DialectTail.exact(model,raw)))return null;
        String best=null;
        for(String word:QwertyCorrection.everyday(ja)){
            int n=word.length();
            if(raw.length()!=n && raw.length()!=n+1)continue;
            int i=0;
            while(i<n && raw.charAt(i)==word.charAt(i))i++;
            boolean duplicate=raw.length()==n+1 && i>0 && raw.charAt(i-1)==raw.charAt(i) &&
                    raw.regionMatches(i+1,word,i,n-i);
            boolean transpose=raw.length()==n && i+1<n && word.charAt(i)==raw.charAt(i+1) &&
                    word.charAt(i+1)==raw.charAt(i) && raw.regionMatches(i+2,word,i+2,n-i-2);
            if(!duplicate && !transpose)continue;
            if(best!=null)return null;
            best=word;
        }
        if(best==null)return null;
        boolean safe=!ja || !model.compoundReading(raw) && !model.modifierPhrase(raw)
                && !model.regional.exact(best) && !raw.endsWith("っ");
        return new Match(FlickKeys.casing(input,best),safe);
    }

    @Override public void run() {
        try {
            if(cancelled())return;
            FlickLexicon lex=FlickLexicon.get(ja);
            if(lex==null || lex.tier(raw)>0 || cancelled())return;
            FlickSearch s=new FlickSearch(raw,ja,hints,lite,deep,this::cancelled);
            if(index!=null)s.personal(index.snapshot(language,raw.length()),regional?null:model);
            if(cancelled())return;
            s.dictionary(regional);
            if(cancelled())return;
            Match result=s.rank(input,neural);
            if(regional && !cancelled())result=withEndings(model,raw,result);
            post(result);
            // An unmarked particle may be part of the spelling. Try the
            // shorter suffix only after the full reading, without replacing
            // a choice already visible. The prefix has not been converted.
            if(weakSplit==null || cancelled() || result!=null && result.extra!=null ||
                    regional && DialectTail.exact(model,raw))return;
            String suffix=FlickKeys.normalize(weakSplit.reading,true);
            if(suffix==null || lex.tier(suffix)>0 || regional && RegionalJapanese.INSTANCE.exact(suffix)
                    || index!=null && index.exact(suffix))return;
            FlickSearch t=new FlickSearch(suffix,true,hints==null?null:
                Arrays.copyOfRange(hints,hints.length-suffix.length(),hints.length),lite,deep,this::cancelled);
            if(index!=null)t.personal(index.snapshot(language,suffix.length()),regional?null:model);
            t.dictionary(regional);
            if(!cancelled())post(weakSplit.join(t.rank(weakSplit.reading,neural)));
        } catch(RuntimeException|LinkageError|OutOfMemoryError invalid) {
            // The application's original conversion and immediate choices remain usable.
        }
    }
    static Match withEndings(QwertyCorrection model,String raw,Match result){
        if(result!=null && result.confident)return result;
        if(DialectTail.exact(model,raw))return FlickKeys.listedVariant(model.regional,raw);
        Match suffix=DialectTail.suggest(model,raw,true);
        if(suffix==null)return result;
        // The first two dictionary choices stay put. A single ambiguous flick
        // can fit two endings (e.g. two directions on the same cell). Let
        // both compete with generated options in the last two slots, but
        // never displace an attested headword or a previously displayed chip.
        if(result!=null && result.reserve!=null){
            String a=suffix.value,b=suffix.alternative;
            if(a.equals(result.value)||a.equals(result.alternative))a=null;
            if(b!=null && (b.equals(result.value)||b.equals(result.alternative)))b=null;
            if(a==null){a=b;b=null;}
            if(a==null)return result;
            if(b!=null && b.length()==raw.length() && !model.regional.listed(result.reserve)
                    && !model.knownReading(result.reserve))return new Match(result.value,result.alternative,a,b,false);
            if(a.equals(result.reserve) || a.equals(result.extra)){
                if(b==null || b.equals(result.reserve) || b.equals(result.extra))return result;
                if(a.equals(result.extra))return result;
                a=b;
            }
            if(result.extra!=null && model.regional.listed(result.extra))return result;
            return new Match(result.value,result.alternative,result.reserve,a,false);
        }
        return DialectTail.append(DialectTail.append(result,suffix.value),suffix.alternative);
    }
    void archived(FlickHistory cold){
        if(cancelled())return;
        PersonalLexicon.Row previous=cold.decision(raw);
        if(previous!=null){
            if(!previous.value.isEmpty() && (regional || !ja || !RegionalJapanese.INSTANCE.exact(previous.value)
                    && !DialectTail.exact(model,previous.value)))
                post(new Match(FlickKeys.casing(input,previous.value),false));
            return;
        }
        FlickHistory.Snapshot group=cold.snapshot(language,raw.length());
        if(group==null || cancelled())return;
        FlickSearch s=new FlickSearch(raw,ja,hints,lite,deep,this::cancelled);
        s.personal(group,regional?null:model);
        post(s.rank(input,neural));
    }
    private void post(Match m){
        if(m!=null && !cancelled())new Handler(Looper.getMainLooper()).post(()->{
            if(!cancelled())SoftCommit.flickResult(this,m);
        });
    }

    // Main-thread merge preserves order and selection across delayed suggestions.
    static QwertyInput.Choice append(QwertyInput.Choice pending,Match more,String shown,int prefix) {
        if(more==null || pending!=null && (pending.explicit || pending.size()>=5))return null;
        String[] slots=new String[4];
        int n=0;
        if(pending!=null)for(int j=1;j<pending.size();j++)slots[n++]=pending.at(j);
        int before=n;
        next: for(String c:new String[]{more.value,more.alternative,more.reserve,more.extra}){
            if(c==null || c.equals(shown))continue;
            for(int k=0;k<n;k++)if(c.equals(slots[k]))continue next;
            slots[n++]=c;
            if(n==slots.length)break;
        }
        if(before==n)return null;
        return new QwertyInput.Choice(shown,slots[0],slots[1],slots[2],slots[3],
                pending==null?0:pending.index,false,pending,prefix);
    }
}
