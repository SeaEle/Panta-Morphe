// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import android.inputmethodservice.InputMethodService;
import android.view.MotionEvent;
import android.view.inputmethod.InputConnection;
import android.view.ViewConfiguration;
import dev.mozkey.bridge.QwertyCorrection.Language;

/** Optional group tracing. A regular flick stays with Gboard. An intentional
 * bend across several keys only opens a manual picker in an idle editor. */
final class FlickSlide {
    private final Glide.Frame frame;
    private FlickBoard board;
    private FlickTrail.Path path;
    private SoftCommit connection;
    private SoftCommit.EraseSession revision;
    private boolean claimed;
    private int epoch,access;
    private long learning,settings;
    private boolean dialect,personal;
    private Language language;
    private Object queued;
    private long began;
    FlickSlide(Glide.Frame frame){this.frame=frame;}

    boolean tracking(){return path!=null;}
    void clear(){
        claimed=false;path=null;board=null;queued=null;connection=null;revision=null;
    }
    void begin(FlickBoard key,MotionEvent ev){
        clear();
        if(key.cell<0 || key.cell==9 || ev.getPointerCount()!=1 ||
                ev.getToolType(0)==MotionEvent.TOOL_TYPE_MOUSE)return;
        InputMethodService ime=SegmentStrip.service();
        if(ime==null || !Settings.bool(ime,Settings.FLICK_TRACE,false) ||
                !EditorPolicy.interactive(ime) || !frame.isShown())return;
        InputConnection ic=ime.getCurrentInputConnection();
        if(!(ic instanceof SoftCommit))return;
        connection=(SoftCommit)ic;
        revision=connection.armErase(true);
        if(!connection.acceptsTrail(ime,revision)){clear();return;}
        epoch=SegmentStrip.glideEpoch();
        learning=QwertyLearning.generation();settings=QwertyLearning.glideGeneration();
        access=QwertyLearning.access(ime,true);
        personal=Settings.bool(ime,Settings.FLICK_TRACE_PERSONAL,true);
        dialect=!RegionalJapanese.OFF.equals(Settings.string(ime,Settings.FLICK_DIALECT,RegionalJapanese.ALL));
        language=key.language;board=key;
        began=ev.getEventTime();
        path=new FlickTrail.Path(language==Language.JAPANESE,key.cell);
    }
    private boolean valid(){
        InputMethodService ime=SegmentStrip.service();
        return ime!=null && connection!=null && frame.isShown() && frame.isAttachedToWindow() &&
            epoch==SegmentStrip.glideEpoch() && settings==QwertyLearning.glideGeneration() &&
            learning==QwertyLearning.generation() && access==QwertyLearning.access(ime,true) &&
            Settings.bool(ime,Settings.FLICK_TRACE,false) &&
            personal==Settings.bool(ime,Settings.FLICK_TRACE_PERSONAL,true) &&
            dialect==!RegionalJapanese.OFF.equals(Settings.string(ime,Settings.FLICK_DIALECT,RegionalJapanese.ALL)) &&
            connection.acceptsTrail(ime,revision);
    }
    boolean route(MotionEvent ev){
        int action=ev.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            if(queued==null || epoch!=SegmentStrip.glideEpoch())clear();
            return false;
        }
        if(claimed && path==null){
            if(action==MotionEvent.ACTION_CANCEL || action==MotionEvent.ACTION_UP)clear();
            return true;
        }
        if(path==null)return false;
        boolean consumed=claimed;
        if(action==MotionEvent.ACTION_CANCEL || ev.getPointerCount()!=1 ||
                action==MotionEvent.ACTION_POINTER_DOWN || epoch!=SegmentStrip.glideEpoch()){
            clear();claimed=consumed && action!=MotionEvent.ACTION_CANCEL && action!=MotionEvent.ACTION_UP;
            return consumed;
        }
        if(action!=MotionEvent.ACTION_MOVE && action!=MotionEvent.ACTION_UP)return consumed;
        long elapsed=ev.getEventTime()-began;
        if(!claimed && elapsed>Math.min(410,ViewConfiguration.getLongPressTimeout())){
            clear();return false;
        }
        if(!FitKeyboard.tracePoint(path)){
            for(int j=0;j<ev.getHistorySize();j++)point(ev.getHistoricalX(j),ev.getHistoricalY(j));
            point(ev.getX(),ev.getY());
        }
        if(!claimed && elapsed>=48 && path.intentional()){
            if(!valid()){clear();return false;}
            claimed=true;
            MotionEvent cancel=MotionEvent.obtainNoHistory(ev);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            try{frame.toGboard(cancel);}finally{cancel.recycle();}
            SoftCommit.qwertyKey(null,false);
        }
        if(action!=MotionEvent.ACTION_UP)return claimed;
        consumed=claimed;
        if(claimed && path.endpoint()>=0 && elapsed<=4200 && valid())finish();
        else clear();
        return consumed;
    }
    private void point(float x,float y){path.add((x-board.x0)/board.dx,(y-board.y0)/board.dy);}
    private void finish(){
        Object token=queued=new Object();
        FlickHistory index=personal?QwertyLearning.flickIndex(SegmentStrip.service()):null;
        QwertyInput.traceWorker(new Decode(token,epoch,settings,path,dialect,index));
        path=null;board=null;claimed=false;
        frame.postDelayed(()->{if(queued==token)clear();},5300);
    }
    // The worker has no editor, keyboard view, field metadata or service.
    private static final class Decode implements Runnable {
        final Object token;final int epoch;final long settings;final FlickTrail.Path trace;
        final boolean dialect;final FlickHistory index;
        Decode(Object token,int epoch,long settings,FlickTrail.Path trace,boolean dialect,FlickHistory index){
            this.token=token;this.epoch=epoch;this.settings=settings;this.trace=trace;this.dialect=dialect;this.index=index;
        }
        boolean stale(){return epoch!=SegmentStrip.glideEpoch() || settings!=QwertyLearning.glideGeneration();}
        public void run(){
            if(stale())return;
            try{
                String[] saved=index==null?null:index.traceWords(trace.ja?Language.JAPANESE:Language.ENGLISH);
                String[] choices=FlickTrail.decode(trace,dialect,saved,this::stale);
                if(!stale())Glide.trailReady(token,choices);
            }catch(RuntimeException|LinkageError|OutOfMemoryError unavailable){
                Glide.trailReady(token,null);
            }
        }
    }
    void ready(Object token,String[] choices){
        if(queued!=token)return;
        if(choices==null || !valid()){clear();return;}
        SegmentStrip.offerGlide(epoch,choices,word->{
            if(queued!=token || !valid())return;
            InputMethodService ime=SegmentStrip.service();
            SoftCommit sc=connection;
            SoftCommit.EraseSession s=revision;
            Language lang=language;
            clear();
            if(sc.insertTrail(ime,s,word))QwertyInput.traceCommitted(ime,lang,word);
        });
    }
}
