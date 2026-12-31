// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import android.content.Context;
import android.inputmethodservice.InputMethodService;
import android.os.SystemClock;
import android.view.inputmethod.EditorInfo;
import dev.mozkey.bridge.QwertyCorrection.Language;
import dev.mozkey.bridge.meltype.DictionaryLoader;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import android.os.Handler;
import android.os.Looper;
import dev.mozkey.bridge.QwertyCorrection.Match;

/**
 * One IME composition. Only SoftCommit accesses mutable instance state, under its lock.
 * No key history, surrounding text queries, network access, or logging of entered text.
 */
final class QwertyInput {
    private static volatile QwertyCorrection model;
    static void traceWorker(Runnable task){extraWorker.execute(task);}
    static void traceCommitted(InputMethodService ime,Language language,String word){
        if(!available(ime))return;
        QwertyLearning.Update update=QwertyLearning.prepare(ime,model,language,word,word,word,null,null,false,true);
        if(update!=null)update.applied(ime,ime.getCurrentInputEditorInfo());
    }
    private static boolean loading;
    private static volatile boolean capable,preparing,failedLarge;
    private static volatile NeuralCorrection large;

    static QwertyCorrection loadedModel() { return model; }

    static boolean supportsLarge(Context c) {
        if (android.os.Build.VERSION.SDK_INT<33) return false;
        try {
            android.app.ActivityManager manager=(android.app.ActivityManager)
                    c.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager==null || manager.isLowRamDevice()) return false;
            android.app.ActivityManager.MemoryInfo memory=new android.app.ActivityManager.MemoryInfo();
            manager.getMemoryInfo(memory);
            return memory.totalMem>=5_500_000_000L;
        } catch (RuntimeException unavailable) { return false; }
    }

    static boolean deepEnabled(Context c,boolean lite,boolean capable) {
        if (lite) return false;
        String preference=Settings.string(c,Settings.QWERTY_DEEP,"auto");
        return "on".equals(preference) || "auto".equals(preference) && capable;
    }

    private static synchronized void warmLarge() {
        if (large!=null || preparing || failedLarge) return;
        preparing=true;
        new Thread(() -> {
            try {
                RomanNet net=RomanLargeWeights.NETWORK;
                if (net!=null) large=new NeuralCorrection(net);
                else failedLarge=true;
            } catch (LinkageError | RuntimeException | OutOfMemoryError unavailable) {
                failedLarge=true; // The primary model can keep serving suggestions.
            } finally { preparing=false; }
        },"panta-qwerty-second").start();
    }
    // Keep at most one queued draft. A rapid series of taps should not make
    // more recent input wait for a backlog of obsolete model evaluations.
    private static final ThreadPoolExecutor extraWorker=new ThreadPoolExecutor(0,1,15,
            TimeUnit.SECONDS,new ArrayBlockingQueue<>(1),
            r -> new Thread(r,"panta-qwerty-extra"),new ThreadPoolExecutor.DiscardOldestPolicy());

    // Contains neither an editor nor an IME reference. A result can only fill
    // a free slot for the current draft. The worker never changes composition.
    static final class Supplement implements Runnable {
        final QwertyCorrection primary;
        final NeuralCorrection helper;
        final String reading,dialect,mode,learning;
        final Match base;
        final float[] bias;
        final long generation=QwertyLearning.generation();
        final boolean usedTouch,lite;
        final TouchEvidence edges,fallbackHints;
        final JapaneseTail fallback;
        volatile boolean cancelled,usingFallback;
        Supplement(QwertyCorrection primary,NeuralCorrection helper,String reading,Match base,
                   float[] bias,String dialect,String mode,String learning,TouchEvidence hints,boolean lite,
                   JapaneseTail fallback) {
            this.primary=primary;
            this.helper=helper;
            this.reading=reading;
            this.base=base;
            // PersonalLexicon publishes a new, read-only array on every change.
            this.bias=bias;
            this.dialect=dialect;
            this.mode=mode;
            this.learning=learning;
            this.usedTouch=hints!=null;
            this.edges=hints==null || lite ? null : hints.snapshot();
            this.fallback=fallback;
            this.fallbackHints=fallback==null ? null : fallback.hints(hints);
            this.lite=lite;
        }
        @Override public void run() {
            try {
                if (cancelled || generation!=QwertyLearning.generation()) return;
                Match last=primary.enrich(reading,base,bias,dialect,lite,edges,helper,()->cancelled,this::offer);
                if (last!=null && last!=base && !last.confident && !cancelled) offer(last);
                // A kana particle can be part of a longer word. Only try
                // that split if no candidate for the whole word survived.
                if (cancelled || posted!=null || last!=null || fallback==null) return;
                String word=fallback.reading;
                Match first=primary.immediate(Language.JAPANESE,word,true,true,lite,dialect,fallbackHints);
                if (cancelled) return;
                Match hit=primary.enrich(word,first,bias,dialect,lite,fallbackHints,helper,()->cancelled,null);
                if (hit!=null && !cancelled) {
                    usingFallback=true;
                    offer(new Match(hit.value,hit.alternative,hit.reserve,hit.extra,false));
                }
            } catch (RuntimeException | LinkageError unavailable) {
                // Failed inference cannot affect the current editor.
            }
        }
        private Match posted;
        private void offer(Match result) {
            if (cancelled || result==posted || result.confident ||
                    posted!=null && result.value.equals(posted.value) && result.alternative==null) return;
            posted=result;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (!cancelled) SoftCommit.qwertySupplement(this,result);
            });
        }
    }

    private Supplement extra;
    private boolean flick;
    private FlickTask gridTask;
    private final FlickEvidence strokes=new FlickEvidence();
    private void cancelExtra() {
        if(gridTask!=null){
            gridTask.cancel();
            extraWorker.remove(gridTask);
            gridTask=null;
        }
        if (extra!=null) {
            extra.cancelled=true;
            extraWorker.remove(extra);
            extra=null;
        }
    }
    private EditorInfo field;
    private Language language;
    private Choice pending;
    private Object lookup;
    private String lastDisplay, lastReading;
    private JapaneseTail tail;
    private List<String[]> segments;
    private String glideReading,glidePrefix="";
    private boolean automaticGlide;
    private long personalGlide=-1;
    private QwertyCorrection.Match glideMatch;
    private long letterUntil, boundaryUntil;
    private boolean terminalN;
    private AlphabetBoundary alphabet;
    private static boolean mixedEnabled(InputMethodService ime) {
        return available(ime) && Settings.bool(ime,Settings.QWERTY_STRONG,true) &&
            !QwertyCorrection.OFF.equals(Settings.string(ime,Settings.QWERTY_JA,QwertyCorrection.SUGGEST)) &&
            !QwertyCorrection.OFF.equals(Settings.string(ime,Settings.QWERTY_EN,QwertyCorrection.SUGGEST));
    }
    void alphabetPage(InputMethodService ime,String display) {
        long now=SystemClock.uptimeMillis();
        AlphabetBoundary saved=null;
        if(terminalN && language==Language.JAPANESE && field!=null && now<=letterUntil &&
                (pending==null || !pending.explicit) && glideReading==null && display.equals(lastDisplay) &&
                mixedEnabled(ime) && field==ime.getCurrentInputEditorInfo())
            saved=AlphabetBoundary.start(field,display,lastReading,now);
        clear();
        alphabet=saved;
    }
    private final TouchEvidence touch=new TouchEvidence();
    private final RimTaps rims=new RimTaps();
    private RimTaps adjusted;

    static final class Choice {
        final String original, replacement, alternative, reserve, extra;
        final int index, prefixLength;
        final boolean selected, explicit;
        // When a third chip appears mid-tap, the original two are still
        // valid for this exact draft. Never accept a stale view after a key.
        final Choice previous;
        Choice(String original, String replacement, String alternative, int index, boolean explicit) {
            this(original,replacement,alternative,index,explicit,null);
        }
        Choice(String original,String replacement,String alternative,int index,boolean explicit,Choice previous) {
            this(original,replacement,alternative,null,index,explicit,previous,0);
        }
        Choice(String original,String replacement,String alternative,String reserve,int index,
               boolean explicit,Choice previous,int prefixLength) {
            this(original,replacement,alternative,reserve,null,index,explicit,previous,prefixLength);
        }
        Choice(String original,String replacement,String alternative,String reserve,String extra,int index,
               boolean explicit,Choice previous,int prefixLength) {
            this.prefixLength=prefixLength;
            this.extra=extra;
            this.previous=previous;
            this.reserve=reserve;
            this.original = original;
            this.replacement = replacement;
            this.alternative = alternative;
            this.index = index;
            this.selected = index != 0;
            this.explicit = explicit;
        }
        static Choice offer(String original,Match match,int index,int prefix,Choice earlier) {
            String first=match.value, second=match.alternative, third=match.reserve;
            if(original.equals(second) || first.equals(second)) second=null;
            if(original.equals(third) || first.equals(third) || third!=null && third.equals(second)) third=null;
            if(second==null) { second=third; third=null; }
            String fourth=match.extra;
            if(fourth!=null && (fourth.equals(original) || fourth.equals(first) ||
                    fourth.equals(second) || fourth.equals(third)))fourth=null;
            if(second==null){second=fourth;fourth=null;}
            else if(third==null){third=fourth;fourth=null;}
            return new Choice(original,first,second,third,fourth,index,false,earlier,prefix);
        }

        // A slower disk lookup can add a chip, or withdraw automatic selection
        // in a conflict. It cannot move the chips that are already visible.
        Choice appendArchived(Match result) {
            String b=alternative,c=reserve;
            for(String word:new String[]{result.value,result.alternative,result.reserve}) {
                if(word==null || original.equals(word) || replacement.equals(word) ||
                        word.equals(b) || word.equals(c)) continue;
                if(b==null)b=word;
                else if(c==null)c=word;
            }
            int chosen=selected && result.confident && replacement.equals(result.value) ? 1 : 0;
            if(index==chosen && b==alternative && c==reserve)return this;
            return new Choice(original,replacement,b,c,extra,chosen,false,this,prefixLength);
        }

        // Only a growing strip may retain tokens from the same draft.
        // Every earlier slot must still be present and in the same order.
        boolean extendsStrip(Choice old) {
            if(old==null)return true;
            if(old.explicit || old.selected || old.size()>=size())return false;
            for(int i=0;i<old.size();i++)if(!old.at(i).equals(at(i)))return false;
            return true;
        }
        boolean includes(Object earlier) {
            for (Choice c=this;c!=null;c=c.previous) if (c==earlier) return true;
            return false;
        }
        int size() { return alternative==null ? 2 : reserve==null ? 3 : extra==null ? 4 : 5; }
        String at(int i) { return i==0 ? original : i==1 ? replacement : i==2 ? alternative : i==3 ? reserve : extra; }

        String label(int i) {
            String value=at(i);
            if (reserve==null || prefixLength<2 || prefixLength>=value.length() ||
                    prefixLength>=original.length() || !value.regionMatches(0,original,0,prefixLength) ||
                    Character.isLowSurrogate(value.charAt(prefixLength))) return value;
            return "…"+value.substring(prefixLength);
        }
    }

    static synchronized void load(Context ctx) {
        QwertyLearning.init(ctx);
        if (model != null || loading || InputMode.simple()) return;
        Context app = ctx.getApplicationContext();
        if (app == null) return;
        loading = true;
        new Thread(() -> {
            try (InputStream stream = app.getAssets().open("mozkey/meltype/meltype_dict.zip")) {
                boolean enabled=Settings.bool(app,Settings.QWERTY_STRONG,true) &&
                        Settings.bool(app,Settings.QWERTY_NET,true) &&
                        !QwertyCorrection.OFF.equals(Settings.string(app,Settings.QWERTY_JA,QwertyCorrection.SUGGEST));
                boolean lite=Settings.bool(app,Settings.QWERTY_LITE,false);
                capable=supportsLarge(app);
                model=QwertyCorrection.configured(DictionaryLoader.fromZipStream(stream),enabled,lite);
                if (enabled && deepEnabled(app,lite,capable)) warmLarge();
                if (!lite && Settings.bool(app,Settings.QWERTY_STRONG,true) &&
                        !QwertyCorrection.OFF.equals(Settings.string(app,Settings.QWERTY_JA,QwertyCorrection.SUGGEST)) &&
                        !"off".equals(Settings.string(app,Settings.GLIDE_MODE,"follow"))) PathRanker.warm();
            } catch (Exception ignored) {
                // A missing dictionary leaves normal typing untouched.
            } finally {
                synchronized (QwertyInput.class) { loading = false; }
            }
        }, "panta-qwerty-dictionary").start();
    }

    static boolean safe(EditorInfo e) {
        return EditorPolicy.predictions(e);
    }

    static boolean available(InputMethodService ime) {
        return model != null && EditorPolicy.interactive(ime) && safe(ime.getCurrentInputEditorInfo());
    }

    static QwertyCorrection predictor(InputMethodService ime) {
        if (!available(ime) || !Settings.bool(ime, Settings.QWERTY_STRONG, true) ||
            QwertyCorrection.OFF.equals(Settings.string(ime, Settings.QWERTY_JA, QwertyCorrection.SUGGEST)))
            return null;
        return model;
    }

    void clear() {
        resetTouch();
        strokes.reset();
        clearChoice();
    }

    private void clearChoice() {
        flick=false;
        terminalN=false;
        alphabet=null;
        cancelExtra();
        lookup=null;
        field = null;
        language = null;
        pending = null;
        lastDisplay = lastReading = null;
        tail=null;
        segments = null;
        glideReading = null;
        glidePrefix = "";
        automaticGlide=false;
        personalGlide=-1;
        glideMatch = null;
        letterUntil = boundaryUntil = 0;
    }

    void key(InputMethodService ime, Language lang, boolean separator) {
        key(ime,lang,separator,(char)0,(char)0);
    }

    void key(InputMethodService ime,Language lang,boolean separator,char primary,char edge) {
        key(ime,lang,separator,primary,edge,(char)0);
    }

    private void resetTouch() {
        touch.reset();
        rims.clear();
        if(adjusted!=null){adjusted.clear();adjusted=null;}
    }

    void key(InputMethodService ime,Language lang,boolean separator,char primary,char edge,char rim) {
        key(ime,lang,separator,primary,edge,rim,(char)0);
    }

    void key(InputMethodService ime,Language lang,boolean separator,char primary,char edge,
             char rim,char fitted) {
        strokes.reset();
        if (!available(ime)) { clear(); return; }
        EditorInfo e = ime.getCurrentInputEditorInfo();
        if (separator && e == field) {
            cancelExtra();
            lookup=null;
            resetTouch();
            boundaryUntil = SystemClock.uptimeMillis() + 900;
            letterUntil = 0;
            return;
        }
        long now=SystemClock.uptimeMillis();
        if (field!=e || language!=lang || now>letterUntil || glideReading!=null ||
                primary==0 || pending!=null && pending.explicit) resetTouch();
        AlphabetBoundary handoff=alphabet;
        if(lang!=Language.ENGLISH || pending!=null && pending.explicit || handoff!=null &&
            (!mixedEnabled(ime) || !handoff.advance(e,primary,now)))handoff=null;
        clearChoice();
        if (lang == null) return;
        terminalN=lang==Language.JAPANESE && primary=='n';
        alphabet=handoff;
        field = e;
        language = lang;
        letterUntil = now + 1200;
        if (primary!=0 && !QwertyCorrection.OFF.equals(mode(ime)) &&
                Settings.bool(ime,Settings.QWERTY_TOUCH,true) &&
                (lang!=Language.JAPANESE || Settings.bool(ime,Settings.QWERTY_STRONG,true))) {
            touch.tap(primary,edge);
            if (lang==Language.JAPANESE) {
                if(fitted!=0 && adjusted==null)adjusted=rims.copy();
                if(adjusted!=null)adjusted.tap(primary,rim==0?fitted:rim);
                rims.tap(primary,rim);
            }
        } else resetTouch();
    }

    void flickKey(InputMethodService ime,Language lang) {
        if(!available(ime) || lang==null){clear();return;}
        long now=SystemClock.uptimeMillis();
        EditorInfo target=ime.getCurrentInputEditorInfo();
        if(!flick || field!=target || language!=lang || now>letterUntil ||
                pending!=null && pending.explicit)strokes.reset();
        resetTouch();
        clearChoice();
        flick=true;
        field=target;
        language=lang;
        letterUntil=now+1200;
        if(QwertyCorrection.OFF.equals(mode(ime)))clear();
    }
    void stroke(InputMethodService ime,int stroke){
        if(flick && !QwertyCorrection.OFF.equals(mode(ime)) &&
                Settings.bool(ime,Settings.FLICK_TOUCH,true))strokes.add(stroke);
    }
    private boolean numbersEnabled(InputMethodService ime){
        return Settings.bool(ime,flick?Settings.FLICK_NUMBERS:Settings.QWERTY_NUMBERS,true);
    }

    void glide(InputMethodService ime,String expected,QwertyCorrection.Match match,boolean automatic,String prefix) {
        glide(ime,expected,match,automatic,prefix,-1);
    }

    void glide(InputMethodService ime,String expected,Match match,boolean automatic,String prefix,long guard) {
        key(ime, Language.JAPANESE, false);
        if (field == null || predictor(ime) == null || !QwertyLearning.checkGlide(ime,guard)) return;
        personalGlide=guard;
        glideReading = expected;
        glidePrefix = prefix;
        glideMatch = match;
        automaticGlide=automatic;
    }

    private String mode(InputMethodService ime) {
        if (field == null || language == null || !available(ime) || field != ime.getCurrentInputEditorInfo() ||
                !QwertyLearning.checkGlide(ime,personalGlide))
            return QwertyCorrection.OFF;
        if(alphabet!=null && !mixedEnabled(ime))return QwertyCorrection.OFF;
        String key = language == Language.ENGLISH ? Settings.QWERTY_EN : Settings.QWERTY_JA;
        if(flick)key=language==Language.ENGLISH?Settings.FLICK_EN:Settings.FLICK_JA;
        return Settings.prefs(ime).getString(key, QwertyCorrection.SUGGEST);
    }

    private static boolean sameKanjiPrefix(String display, String replacement) {
        for (int i = 0; i < display.length() && i < replacement.length(); i++) {
            char c = display.charAt(i);
            if (c != replacement.charAt(i)) break;
            if (c >= '一' && c <= '鿿') return true;
        }
        return false;
    }

    private Choice convertedRim(String display,String reading,String dialect,List<String[]> pieces) {
        Choice prior=rims.converted(model,display,reading,dialect,pieces);
        return prior==null && adjusted!=null
                ? adjusted.converted(model,display,reading,dialect,pieces) : prior;
    }

    void compose(InputMethodService ime, String display, String reading, boolean converted) {
        compose(ime,display,reading,converted,null);
    }

    void compose(InputMethodService ime,String display,String reading,boolean converted,List<String[]> pieces) {
        cancelExtra();
        lookup=null;
        if (pending != null && pending.explicit && pending.original.equals(display)) return;
        if (!flick && converted && tail==null && pending != null && pending.original.equals(display) &&
                language == Language.JAPANESE && sameKanjiPrefix(display, pending.replacement)) {
            // A suffix proposal made from the display already has the original kanji prefix.
            // Don't replace it with the phonetic rendering on the next live-conversion update.
            pending = new Choice(display,pending.replacement,pending.alternative,pending.reserve,pending.extra,0,false,null,pending.prefixLength);
            lastReading = reading;
            return;
        }
        if (letterUntil == 0 || SystemClock.uptimeMillis() > letterUntil) {
            resetTouch();
            if (lastDisplay != null && !lastDisplay.equals(display)) clear();
            return;
        }
        pending = null;
        tail=null;
        String mode = mode(ime);
        if (QwertyCorrection.OFF.equals(mode) || display.isEmpty() || display.length() > 64) {
            resetTouch();
            return;
        }
        if(alphabet!=null && language==Language.ENGLISH) {
            String candidate=alphabet.proposal(display,reading,SystemClock.uptimeMillis());
            lastDisplay=display;
            lastReading=reading;
            if(candidate!=null)pending=new Choice(display,candidate,null,0,false);
            return;
        }
        if (language == Language.ENGLISH && converted) return;
        if ((KeyErrors.hasNumber(reading) || KeyErrors.hasNumber(display)) &&
                !numbersEnabled(ime)) return;
        if (glideReading != null && (!reading.equals(glideReading) ||
                !display.startsWith(glidePrefix) || display.length()<=glidePrefix.length())) return;
        if (!display.equals(lastDisplay)) segments = null;
        lastDisplay = display;
        lastReading = reading;
        if(flick){
            composeFlick(ime,display,reading,converted,pieces,mode);
            return;
        }
        if (glideReading != null) {
            // Gboard builds the reading with successive composition updates.
            // A proposal belongs only to the complete reading of this specific glide.
            if (glideMatch == null) return;
            // Conversion may replace any candidate by the actual display.
            // Compact without reordering or carrying its automatic flag over.
            String[] candidates=new String[4];
            int count=0;
            next: for(String word:new String[]{glideMatch.value,glideMatch.alternative,
                    glideMatch.reserve,glideMatch.extra}) {
                if(word==null || word.equals(display))continue;
                for(int i=0;i<count;i++)if(word.equals(candidates[i]))continue next;
                candidates[count++]=word;
            }
            if(count==0)return;
            int index=!converted && glideMatch.confident && QwertyCorrection.AUTO.equals(mode)
                    && candidates[0].equals(glideMatch.value) ? 1 : 0;
            pending=new Choice(display,candidates[0],candidates[1],candidates[2],candidates[3],
                    index,false,null,glidePrefix.length());
            return;
        }
        boolean enhanced=language==Language.JAPANESE && Settings.bool(ime, Settings.QWERTY_STRONG, true);
        boolean honorific=enhanced && converted && model.convertedHonorific(display,reading,pieces);
        boolean useNet=enhanced && !honorific && Settings.bool(ime,Settings.QWERTY_NET,true);
        if (touch.length!=0 && !Settings.bool(ime,Settings.QWERTY_TOUCH,true)) resetTouch();
        if(adjusted!=null && (!enhanced || TapProfiles.active(ime)==null)){
            adjusted.clear();adjusted=null;
        }
        boolean lite=useNet && Settings.bool(ime,Settings.QWERTY_LITE,false);
        boolean deep=useNet && deepEnabled(ime,lite,capable);
        if (deep && large==null && !preparing && !failedLarge) warmLarge();
        float[] bias=useNet ? QwertyLearning.bias(ime) : null;
        String dialect=enhanced ? Settings.string(ime,Settings.QWERTY_DIALECT,RegionalJapanese.ALL) :
                RegionalJapanese.OFF;
        TouchEvidence hints=touch.active() || useNet && !lite && touch.length>=5 ? touch : null;
        JapaneseTail span=useNet ? JapaneseTail.locate(model,display,reading,dialect,pieces) : null;
        if(useNet && converted && pieces!=null) {
            JapaneseTail end=JapaneseTail.convertedEnd(model,display,reading,dialect,pieces);
            // A particle can delimit a longer, partially converted word.
            // Do not mistake a particle inside the open word for a better cut.
            if(end!=null && (span==null || span.prefix.length()>end.prefix.length())) {
                if(end.protect()) {
                    pending=convertedRim(display,reading,dialect,pieces);
                    return;
                }
                tail=end;
                hints=tail.hints(touch);
            }
        }
        String query=tail==null ? reading : tail.reading;
        Match base=honorific ? null : model.immediate(language,query,enhanced,useNet,lite,dialect,hints);
        Match m=QwertyLearning.personalize(ime,model,language,query,base,false);
        JapaneseTail fallback=null;
        if (useNet && m==base && tail==null) {
            if (span!=null && span.protect()) return;
            if (span!=null && span.routeFirst(m)) tail=span;
            else if (m==null && span!=null && !span.known) fallback=span;
            if (tail!=null) {
                // Only the open last word goes to the worker or the learned
                // dictionary. Never transfer ambiguous edges from a prefix.
                query=tail.reading;
                hints=tail.hints(touch);
                base=model.immediate(language,query,true,true,lite,dialect,hints);
                m=QwertyLearning.personalize(ime,model,language,query,base,false);
            }
        }
        // Add only to the current unpicked reading. An explicit personal decision,
        // a converted surface and the already converted prefix take precedence.
        if (enhanced && !honorific && m==base && (m==null || !m.confident && m.reserve==null) &&
                query.equals(tail==null ? display : tail.surface)) {
            String repair=rims.repair(model,query,dialect);
            if(repair==null && adjusted!=null)repair=adjusted.repair(model,query,dialect);
            if (repair!=null) m=base=Match.append(query,m,repair);
        }
        if (useNet && m==base && (m==null || !m.value.equals(tail==null?display:tail.surface)) &&
                (model.extraAllowed(query,m,dialect) || model.canAppend(query,m,dialect,deep && large!=null))) {
            extra=new Supplement(model,deep ? large : null,query,m,bias,dialect,mode,
                    Settings.string(ime,Settings.QWERTY_LEARN,"learn"),hints,lite,fallback);
            extraWorker.execute(extra);
        }
        if (language!=Language.JAPANESE || enhanced)
            lookup=QwertyLearning.search(ime,model,language,query,m);
        if (tail!=null) m=tail.join(m);
        if (m == null || m.value.equals(display)) {
            if (useNet && converted && tail==null && m==base)
                pending=convertedRim(display,reading,dialect,pieces);
            return;
        }
        boolean auto = !converted && m.confident && !KeyErrors.hasNumber(display) &&
                       QwertyCorrection.AUTO.equals(mode);
        pending=Choice.offer(display,m,auto?1:0,tail==null ? 0 : tail.prefix.length(),null);
    }

    private void composeFlick(InputMethodService ime,String display,String reading,boolean converted,
                              List<String[]> pieces,String mode){
        boolean ja=language==Language.JAPANESE;
        String dialect=Settings.string(ime,Settings.FLICK_DIALECT,RegionalJapanese.ALL);
        boolean regional=ja && !RegionalJapanese.OFF.equals(dialect);
        if(ja && converted && model.convertedHonorific(display,reading,pieces))return;
        String query=reading;
        JapaneseTail weak=null;
        if(ja){
            JapaneseTail span=JapaneseTail.locate(model,display,reading,dialect,pieces);
            if(span!=null && span.protect())return;
            if(span!=null && !span.known && (span.marked || reading.length()>=7)){
                if(!span.marked && !converted && display.equals(reading) && reading.length()<=24 &&
                        FlickKeys.normalize(reading,true)!=null)weak=span;
                else {tail=span;query=tail.reading;}
            }
        }
        String raw=FlickKeys.normalize(query,ja);
        if(raw==null || FlickTask.protectedInput(model,ja,raw,regional))return;
        // A multi-segment kanji conversion with no unique last-word mapping
        // must never be replaced by an inferred reading for the whole sentence.
        if(converted && tail==null && (pieces==null || pieces.size()!=1) &&
                !display.equals(reading)) {
            for(int i=0;i<display.length();i++)if(display.charAt(i)>='一' && display.charAt(i)<='鿿')return;
        }
        FlickHistory history=QwertyLearning.flickIndex(ime);
        if(history!=null && history.exact(raw) && history.decision(raw)==null)return;
        gridTask=new FlickTask(ime,language,raw,query,mode,strokes,history,capable,weak,model);
        Match hit=gridTask.fast(model);
        if(tail!=null)hit=tail.join(hit);
        if(hit!=null && !display.equals(hit.value)){
            boolean auto=!converted && weak==null && hit.confident && !KeyErrors.hasNumber(display)
                    && QwertyCorrection.AUTO.equals(mode);
            pending=Choice.offer(display,hit,auto?1:0,tail==null?0:tail.prefix.length(),null);
        }
        extraWorker.execute(gridTask);
        QwertyLearning.searchFlick(ime,gridTask);
    }

    boolean flickResult(InputMethodService ime,String display,FlickTask task,Match result){
        if(!flick || task==null || gridTask!=task || !display.equals(lastDisplay) ||
                result==null || result.confident || SystemClock.uptimeMillis()>letterUntil ||
                !task.input.equals(tail==null?lastReading:tail.reading) ||
                tail!=null && !tail.whole.equals(lastReading) || !task.valid(ime,mode(ime)))return false;
        Choice next=FlickTask.append(pending,tail==null?result:tail.join(result),display,
                tail==null?0:tail.prefix.length());
        if(next==null)return false;
        pending=next;
        return true;
    }

    boolean supplement(InputMethodService ime,String display,Supplement task,Match result) {
        if (task!=extra || task.cancelled || model!=task.primary || result==null || result.confident ||
                language!=Language.JAPANESE || glideReading!=null || !display.equals(lastDisplay) ||
                !task.reading.equals(tail==null ? lastReading : tail.reading) ||
                tail!=null && !tail.whole.equals(lastReading) || SystemClock.uptimeMillis()>letterUntil ||
                !task.mode.equals(mode(ime)) || !Settings.bool(ime,Settings.QWERTY_STRONG,true) ||
                !Settings.bool(ime,Settings.QWERTY_NET,true) ||
                task.lite!=Settings.bool(ime,Settings.QWERTY_LITE,false) ||
                task.helper!=null && !deepEnabled(ime,task.lite,capable) ||
                !task.dialect.equals(Settings.string(ime,Settings.QWERTY_DIALECT,RegionalJapanese.ALL)) ||
                !task.learning.equals(Settings.string(ime,Settings.QWERTY_LEARN,"learn")) ||
                task.generation!=QwertyLearning.generation() ||
                task.usedTouch && !Settings.bool(ime,Settings.QWERTY_TOUCH,true) ||
                (KeyErrors.hasNumber(display) || KeyErrors.hasNumber(lastReading)) &&
                        !Settings.bool(ime,Settings.QWERTY_NUMBERS,true)) return false;
        JapaneseTail span=task.usingFallback ? task.fallback : tail;
        if (span!=null && !span.whole.equals(lastReading)) return false;
        String word=span==null ? lastReading : span.reading;
        Match local=QwertyLearning.personalize(ime,model,language,word,result,false);
        if (local!=result && !task.usingFallback) return false;
        if (span!=null) result=span.join(local);
        if (result==null || display.equals(result.value)) return false;
        Choice next=Choice.offer(display,result,0,span==null ? 0 : span.prefix.length(),pending);
        if(!next.extendsStrip(pending))return false;
        if (task.usingFallback) { tail=span; lookup=null; }
        pending=next;
        return true;
    }

    boolean archived(InputMethodService ime,String display,Object ticket,QwertyCorrection.Match result) {
        if (ticket==null || lookup!=ticket || !display.equals(lastDisplay) ||
                QwertyCorrection.OFF.equals(mode(ime)) || pending!=null && pending.explicit ||
                language==Language.JAPANESE && !Settings.bool(ime,Settings.QWERTY_STRONG,true) ||
                KeyErrors.hasNumber(display) && !Settings.bool(ime,Settings.QWERTY_NUMBERS,true)) return false;
        cancelExtra();
        lookup=null;
        if (tail!=null) {
            if (!tail.whole.equals(lastReading)) return false;
            result=tail.join(result);
        }
        if (result==null || display.equals(result.value)) pending=null;
        else if(pending==null) pending=Choice.offer(display,result,0,tail==null?0:tail.prefix.length(),null);
        else pending=pending.appendArchived(result);
        return true;
    }

    Choice choice() { return pending; }

    /** The stock spellchecker can be enabled independently of our correction mode.
     * In reading-preserving mode its reply is a manual chip, never a replacement.
     * Do not convert an existing kanji prefix back to kana for an entire sentence. */
    boolean stockOption(InputMethodService ime,String display,String reading,String response) {
        if(!LiveTyping.protects(ime) || flick || language!=Language.JAPANESE || glideReading!=null ||
                !display.equals(lastDisplay) || !reading.equals(lastReading) || tail!=null ||
                QwertyCorrection.OFF.equals(mode(ime)) || pending!=null && pending.explicit ||
                (segments!=null && segments.size()>1 && !display.equals(reading)))return false;
        int tab=response.indexOf('\t');
        if(tab<=0 || response.length()>132 || response.indexOf('\t',tab+1)>=0)return false;
        String corrected=response.substring(tab+1);
        if(corrected.equals(reading) || PersonalLexicon.kana(corrected)==null ||
                Math.abs(corrected.length()-reading.length())>2 || reading.length()<2 ||
                PersonalLexicon.trigger(Language.JAPANESE,reading)==null)return false;
        Choice next=FlickTask.append(pending,new Match(corrected,false),display,0);
        if(next==null)return false;
        pending=next;
        return true;
    }

    void segments(String shown,String reading,List<String[]> parts,boolean picked) {
        if(picked){terminalN=false;alphabet=null;}
        if (picked || tail!=null && !tail.whole.equals(reading)) {
            cancelExtra(); pending=null; lookup=null; tail=null;
        }
        if (lastDisplay==null || !lastDisplay.equals(shown) || language!=Language.JAPANESE) return;
        segments=parts;
        lastReading=reading;
    }

    Choice visible(InputMethodService ime, String written) {
        if (pending != null && (!pending.original.equals(written) || QwertyCorrection.OFF.equals(mode(ime)) ||
                KeyErrors.hasNumber(written) && !numbersEnabled(ime)))
            clear();
        return pending;
    }

    boolean select(Choice choice, int index) {
        if (pending==null || choice==null || !pending.includes(choice) ||
                index<0 || index>=choice.size() || index>=pending.size() ||
                !choice.at(index).equals(pending.at(index))) return false;
        cancelExtra();
        lookup=null;
        pending = new Choice(pending.original,pending.replacement,pending.alternative,pending.reserve,pending.extra,index,true,null,pending.prefixLength);
        return true;
    }

    static final class Result {
        final String value;
        private final QwertyLearning.Update training;
        private final EditorInfo source;
        Result(String value, QwertyLearning.Update training, EditorInfo source) {
            this.value=value;
            this.training=training;
            this.source=source;
        }
        void applied() {
            if (training!=null) training.applied(SegmentStrip.service(),source);
        }
    }

    boolean awaitingChoice(InputMethodService ime,String written,boolean separator){
        return pending!=null && pending.explicit && language==Language.JAPANESE &&
                !flick && glideReading==null && LiveTyping.active(ime) &&
                field==ime.getCurrentInputEditorInfo() && written.equals(lastDisplay) &&
                written.equals(pending.original) && lastReading!=null &&
                (separator || boundaryUntil>0 && SystemClock.uptimeMillis()<=boundaryUntil) &&
                !QwertyCorrection.OFF.equals(mode(ime));
    }

    // Enter before the idle timer can convert a kana draft for the first time.
    // A matching display alone is insufficient: the native commit must attest
    // both the whole new surface and the same reading as the selected draft.
    boolean sameNativeCommit(String incoming,String proof) {
        if(proof==null || proof.isEmpty() || proof.length()>600 || incoming.isEmpty() ||
                lastReading==null || lastReading.isEmpty())return false;
        StringBuilder display=new StringBuilder(),reading=new StringBuilder();
        for(String line:proof.split("\n")) {
            int cut=line.indexOf('\t');
            if(cut<=0 || cut==line.length()-1 || line.indexOf('\t',cut+1)!=-1)return false;
            display.append(line,0,cut);reading.append(line,cut+1,line.length());
        }
        if(!incoming.contentEquals(display))return false;
        String from=lastReading, to=reading.toString();
        if(from.length()!=to.length())return false;
        for(int i=0;i<from.length();i++){
            char a=from.charAt(i),b=to.charAt(i);
            if(a>='ａ' && a<='ｚ')a-=0xfee0;
            if(b>='ａ' && b<='ｚ')b-=0xfee0;
            if(a!=b && !(a=='n' && b=='ん' && i==from.length()-1))return false;
        }
        return true;
    }

    /** Consume once, then wait for the editor to accept the replacement before learning. */
    Result commit(InputMethodService ime, String written, String value, boolean separator, boolean finishing) {
        try {
            return prepare(ime,written,value,separator,finishing);
        } finally {
            clear();
        }
    }

    CorrectionReading conversion(InputMethodService ime) {
        if (language!=Language.JAPANESE || pending==null || !pending.selected || !pending.explicit
                || QwertyCorrection.OFF.equals(mode(ime)) || !MozkeyBridge.isBound()
                || MozkeyBridge.cursorInside() || MozkeyBridge.temporaryAscii()) return null;
        return CorrectionReading.plan(pending,lastReading,SegmentStrip.parseSegments(MozkeyBridge.segments()));
    }

    // Save only a provisional learning update when reopening a reading. Application
    // still requires a matching native commit and a successful write to the editor.
    Result prepare(InputMethodService ime, String written, String value, boolean separator, boolean finishing) {
        Choice c = pending;
        if (field==null || !written.equals(lastDisplay) || !value.startsWith(written) ||
                c!=null && !written.equals(c.original)) return null;
        String mode = mode(ime);
        if (QwertyCorrection.OFF.equals(mode)) return null;
        if (KeyErrors.hasNumber(written) && !numbersEnabled(ime)) return null;
        String tail = value.substring(written.length());
        if (!tail.isEmpty() && (tail.length() != 1 || " \n　。、!?！？,.".indexOf(tail.charAt(0)) < 0)) return null;
        boolean boundary = separator || !tail.isEmpty() ||
            (boundaryUntil > 0 && SystemClock.uptimeMillis() <= boundaryUntil);
        boolean manual=c!=null && c.explicit;
        if (finishing && !manual && !boundary) return null; // e.g. focus loss
        boolean auto=c!=null && !manual && c.selected && boundary && QwertyCorrection.AUTO.equals(mode);
        String result=manual || auto ? c.at(c.index) : written;
        String chosen=manual ? (c.selected ? result : c.replacement) : null;
        QwertyLearning.Update learn=null;
        if (!auto && !automaticGlide && alphabet==null) {
            if(flick && gridTask!=null && gridTask.weakSplit!=null &&
                    result.startsWith(gridTask.weakSplit.prefix))this.tail=gridTask.weakSplit;
            if (this.tail!=null && manual && this.tail.whole.equals(lastReading) &&
                    result.startsWith(this.tail.prefix) && chosen.startsWith(this.tail.prefix)) {
                int start=this.tail.prefix.length();
                learn=QwertyLearning.prepare(ime,model,language,this.tail.surface,
                        this.tail.reading,result.substring(start),null,chosen.substring(start),false,flick);
            } else if (this.tail==null || !manual && segments!=null && segments.size()>1) {
                learn=QwertyLearning.prepare(ime,model,language,written,
                        lastReading,result,segments,chosen,glideReading!=null,flick);
            }
        }
        return new Result(result+tail,learn,field);
    }
}
