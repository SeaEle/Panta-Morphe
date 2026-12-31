// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import android.content.Context;
import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.view.inputmethod.EditorInfo;
import dev.mozkey.bridge.QwertyCorrection.Language;
import dev.mozkey.bridge.QwertyCorrection.Match;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/** Per-IME learning from finalised words. Never queries the editor or Gboard history. */
final class QwertyLearning {
    private static final ExecutorService worker=Executors.newSingleThreadExecutor(
        r -> new Thread(r,"panta-word-store"));
    private static final AtomicLong epoch=new AtomicLong();
    private static volatile Session current;
    private static volatile boolean starting, erasing, failed;
    private static final int OFF=0, READ=1, LEARN=2;
    private QwertyLearning() {}

    static final class Session {
        volatile PersonalLexicon index;
        volatile Object requested;
        final WordDatabase db;
        Session(WordDatabase db) throws Exception {
            this.db=db;
            try { index=db.load(); }
            catch (Exception e) { db.close(); throw e; }
        }
        void update(PersonalLexicon.Row entry) throws Exception {
            PersonalLexicon.Row row=db.add(entry);
            index.publish(row);
            if (index.size()+index.preferences()>WordDatabase.HOT+1024) index=db.load();
        }
        boolean archived() {
            PersonalLexicon hot=index;
            return db.words()+db.choices()>hot.size()+hot.preferences();
        }
    }

    private static int access(Context ctx) {
        String preference=Settings.string(ctx,Settings.QWERTY_LEARN,"learn");
        String global=Settings.string(ctx,"history_learning_level","DEFAULT_HISTORY");
        if ("off".equals(preference) || "NO_HISTORY".equals(global) ||
                !Settings.bool(ctx,"use_history_suggest",true)) return OFF;
        return "learn".equals(preference) && "DEFAULT_HISTORY".equals(global) ? LEARN : READ;
    }

    static int access(Context ctx,boolean flick) {
        int level=access(ctx);
        if(!flick || level==OFF)return level;
        String choice=Settings.string(ctx,Settings.FLICK_LEARN,"follow");
        return "off".equals(choice)?OFF:"read".equals(choice)?READ:level;
    }
    static FlickHistory flickIndex(InputMethodService ime){
        Session session=current;
        return session==null || erasing || !QwertyInput.available(ime) || access(ime,true)==OFF ?
                null:session.index.flick;
    }
    static boolean archivedFlick(){
        Session session=current;
        return session!=null && session.archived();
    }
    // The database and its keyed index stay on their single owner thread.
    // A lookup is bounded and cannot choose an automatic replacement.
    static void searchFlick(InputMethodService ime,FlickTask ticket){
        Session session=current;
        if(session==null || ticket.index==null || !session.archived() || access(ime,true)==OFF)return;
        Context app=ime.getApplicationContext();
        if(app==null)return;
        session.requested=ticket.archiveId;
        worker.execute(()->{
            if(ticket.cancelled() || current!=session || session.requested!=ticket.archiveId ||
                    access(app,true)==OFF)return;
            try {
                String keys=PersonalLexicon.trigger(ticket.language,ticket.raw);
                FlickHistory cold=session.db.nearby(ticket.language,keys,"~"+ticket.raw).flick;
                if(!ticket.cancelled() && current==session && session.requested==ticket.archiveId &&
                        access(app,true)!=OFF)ticket.archived(cold);
            } catch(Exception ignored){failed=true;}
        });
    }

    static synchronized void init(Context context) {
        if (context==null || starting || erasing || current!=null || access(context)==OFF ||
                InputMode.simple() || Tutorial.active()) return;
        Context app=context.getApplicationContext();
        if (app==null) return;
        long generation=epoch.get();
        starting=true;
        worker.execute(() -> {
            try {
                if (generation!=epoch.get() || access(app)==OFF) return;
                Session ready=new Session(WordDatabase.open(app));
                synchronized (QwertyLearning.class) {
                    if (generation==epoch.get()) { current=ready; failed=false; }
                    else ready.db.close();
                }
            } catch (Exception unavailable) {
                // Locked, temporarily full, or no keystore. Never fall back to a plain file.
                failed=true;
            } finally { starting=false; }
        });
    }

    static long generation() { return epoch.get(); }
    static void queueFit(Runnable job){worker.execute(job);}
    static boolean canFit(Context ctx){return !erasing && access(ctx)==LEARN;}
    static boolean usesHistory(Context ctx, boolean flick) { return access(ctx, flick) != OFF; }
    static boolean canUseFit(Context ctx){return !erasing && access(ctx)!=OFF;}

    // Do not keep a reference to the user's index in a pending UI callback.
    // Switching settings off and on must not revive a result from the old drag.
    private static final AtomicLong pathEpoch=new AtomicLong();
    static long glideGeneration() { return pathEpoch.get(); }

    static void invalidateGlides() {
        pathEpoch.incrementAndGet();
        SegmentStrip.invalidatePick();
    }

    static PersonalLexicon glideIndex(InputMethodService ime) {
        Session session=current;
        if (session==null || erasing || QwertyInput.predictor(ime)==null || access(ime)==OFF ||
                Settings.bool(ime,Settings.QWERTY_LITE,false) ||
                !Settings.bool(ime,Settings.QWERTY_PERSONAL_GLIDE,true) || GlideLog.on()) return null;
        return session.index;
    }

    static boolean checkGlide(InputMethodService ime,long token) {
        return token<0 || token==glideGeneration() && glideIndex(ime)!=null;
    }

    static float[] bias(InputMethodService ime) {
        Session session=current;
        return session==null || !QwertyInput.available(ime) || access(ime)==OFF ?
                null : session.index.bias();
    }

    private static boolean preserve(InputMethodService ime,QwertyCorrection model,String reading) {
        return !Settings.bool(ime,Settings.QWERTY_STRONG,true) || model.protectedForm(reading) ||
                (model.regional.exact(reading) || DialectTail.exact(model,reading)) && !RegionalJapanese.OFF.equals(
                        Settings.string(ime,Settings.QWERTY_DIALECT,RegionalJapanese.ALL));
    }

    static Match personalize(InputMethodService ime,QwertyCorrection model,Language lang,
                             String reading,Match base,boolean glide) {
        Session session=current;
        if (session==null || !QwertyInput.available(ime) || access(ime)==OFF) return base;
        if (lang==Language.JAPANESE && preserve(ime,model,reading)) return base;
        return session.index.suggest(model,lang,reading,base,glide);
    }

    /** Look up uncommon words off the input thread. A late result may offer an
     * additional choice, but cannot switch on automatic replacement. */
    static Object search(InputMethodService ime,QwertyCorrection model,Language lang,
                         String reading,Match base) {
        Session session=current;
        if (session==null || !session.archived() || !QwertyInput.available(ime) ||
                access(ime)==OFF || lang==Language.JAPANESE &&
                preserve(ime,model,reading)) return null;
        String keys=PersonalLexicon.trigger(lang,reading);
        if (keys==null || session.index.decided(lang,keys)) return null;
        Context app=ime.getApplicationContext();
        if (app==null) return null;
        Object ticket=new Object();
        session.requested=ticket;
        worker.execute(() -> {
            if (current!=session || session.requested!=ticket || access(app)==OFF) return;
            try {
                PersonalLexicon cold=session.db.nearby(lang,keys);
                Match result=cold.suggest(model,lang,reading,base,false);
                if (base==result || current!=session || session.requested!=ticket) return;
                new Handler(Looper.getMainLooper()).post(() -> {
                    if (current==session && session.requested==ticket && access(app)!=OFF)
                        SoftCommit.qwertyArchived(ticket,result);
                });
            } catch (Exception unavailable) { failed=true; }
        });
        return ticket;
    }

    /** Prepared for one commit. The worker only receives validated word records, never
     * the editor, surrounding text, app identity or an entire multi-segment sentence. */
    static final class Update {
        private boolean flick;
        private final long generation=epoch.get();
        private final List<PersonalLexicon.Row> rows=new ArrayList<>();
        private void add(PersonalLexicon.Row entry) { if (entry!=null) rows.add(entry); }

        void applied(InputMethodService ime,EditorInfo source) {
            if (rows.isEmpty() || ime==null || source!=ime.getCurrentInputEditorInfo() ||
                    !QwertyInput.available(ime) || access(ime,flick)!=LEARN || generation!=epoch.get()) return;
            Context app=ime.getApplicationContext();
            if (app==null || erasing || current==null && !starting) return;
            worker.execute(() -> {
                Session session=current;
                if (session==null || generation!=epoch.get() || access(app,flick)!=LEARN || session.db.atCapacity()) return;
                try {
                    for (PersonalLexicon.Row row:rows) {
                        if (generation!=epoch.get()) return;
                        session.update(row);
                    }
                    failed=false;
                } catch (WordDatabase.Capacity full) { failed=false; }
                  catch (Exception unavailable) { failed=true; }
            });
        }
    }

    static Update prepare(InputMethodService ime,QwertyCorrection model,Language lang,String written,String reading,
                          String result,List<String[]> parts,String chosen,boolean glide) {
        return prepare(ime,model,lang,written,reading,result,parts,chosen,glide,false);
    }
    static Update prepare(InputMethodService ime,QwertyCorrection model,Language lang,String written,String reading,
                          String result,List<String[]> parts,String chosen,boolean glide,boolean flick) {
        if (lang==null || !QwertyInput.available(ime) || access(ime,flick)!=LEARN || erasing ||
                (!flick && lang==Language.JAPANESE && !Settings.bool(ime,Settings.QWERTY_STRONG,true))) return null;
        Update update=new Update();
        update.flick=flick;
        if (chosen!=null) {
            // Explicitly choosing the original is a veto of the automatic suggestion.
            boolean keep=result.equals(written);
            if (parts!=null && parts.size()>1) {
                // The live converter can split a single mistyped word into several
                // segments. Strip unchanged earlier segments, including their kanji.
                int shown=0,source=0,i=0;
                for (;i<parts.size()-1;i++) {
                    // Keep the longest confirmed word, even when its unchanged
                    // first syllables form a complete converter segment.
                    if (model.knownReading(chosen.substring(shown)) ||
                            flick && (model.regional.exact(chosen.substring(shown)) ||
                                    DialectTail.exact(model,chosen.substring(shown)))) break;
                    String[] piece=parts.get(i);
                    if (piece[0].isEmpty() || !chosen.startsWith(piece[0],shown) ||
                            !reading.startsWith(piece[1],source)) break;
                    shown+=piece[0].length();
                    source+=piece[1].length();
                }
                String target=chosen.substring(shown);
                if (i<parts.size()-1 && !model.knownReading(target) &&
                        !(flick && (model.regional.exact(target) || DialectTail.exact(model,target)))) return null;
                chosen=target;
                reading=reading.substring(source);
            }
            update.add(flick?FlickHistory.choice(lang,reading,keep ? "" : chosen):
                    PersonalLexicon.decision(lang,reading,keep ? "" : chosen,glide));
            if (!keep) update.add(PersonalLexicon.word(lang,chosen,chosen));
            return update;
        }
        if (parts!=null && parts.size()>1) {
            // A correction may span segments. Learn only what was actually committed.
            if (result.equals(written)) for (String[] segment:parts)
                update.add(PersonalLexicon.word(lang,segment[1],segment[0]));
        } else {
            update.add(PersonalLexicon.word(lang,reading,result));
        }
        return update;
    }

    static String summary(Context ctx) {
        if (erasing) return "削除しています…";
        if (access(ctx)==OFF) return "学習はオフです。保存済みのデータはここから削除できます";
        if (failed) return "学習データを保存または読み込みできません。通常の補正は使えます";
        Session session=current;
        if (session==null) return starting ? "学習データを読み込んでいます…" : access(ctx)==READ ? "新しい語は学習しません" : "入力を始めると学習します";
        if (session.db.atCapacity()) return "保存上限または空き容量のため、学習済みの語だけを使っています";
        long used=session.db.bytes()+TapProfiles.payloadBytes();
        String size=used<1_000_000 ? (used+999)/1000+" KB" : used/1_000_000+" MB";
        return "単語 "+session.db.words()+" 件、補正の選択 "+session.db.choices()+" 件（"+size+" / 1 GB）";
    }

    static boolean busy() { return starting || erasing; }

    static synchronized void erase(Context context,Runnable done) {
        if (erasing) return;
        Context app=context.getApplicationContext();
        erasing=true;
        epoch.incrementAndGet();
        TapProfiles.invalidate();
        invalidateGlides();
        SoftCommit.qwertyKey(null,false);
        Session old=current;
        current=null;
        worker.execute(() -> {
            try {
                if (old!=null) old.db.close();
                try { TapProfiles.erase(app); } finally { WordDatabase.erase(app); }
                failed=false;
            } catch (Exception unavailable) { failed=true; }
            finally {
                erasing=false;
                if (!failed) init(app);
                new Handler(Looper.getMainLooper()).post(done);
            }
        });
    }
}
