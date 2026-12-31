// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import java.util.*;
import java.util.function.BooleanSupplier;
import dev.mozkey.bridge.QwertyCorrection.Match;
import dev.mozkey.bridge.QwertyCorrection.Language;

/** Weighted Damerau search on the kana/Latin keys. The traversal has a hard
 * work limit, is cancellable, and runs off the UI thread. */
final class FlickSearch {
    static final int ROOM=40, INF=1000;
    private static final class Regional {
        static final FlickLexicon DATA=FlickLexicon.make(RegionalJapanese.INSTANCE.words,true,2);
    }
    static FlickLexicon regionIndex(){return Regional.DATA;}
    static void warm(boolean ja,boolean dialect){
        FlickLexicon.get(ja);
        if(ja && dialect)Regional.DATA.getClass();
    }
    final String raw;
    final boolean ja,number;
    final int n;
    final char[] source;
    final int[] hints;
    final int[][] dp;
    final char[] path;
    final int[] costs;
    final String[] pool=new String[ROOM];
    final int[] tiers=new int[ROOM],distances=new int[ROOM],counts=new int[ROOM];
    final boolean[] regions=new boolean[ROOM];
    final float[] scores=new float[ROOM];
    private final BooleanSupplier cancelled;
    final boolean lite,large;
    final int cap;
    int size,visits,remaining;
    private int worst;
    private boolean zone;
    boolean exhausted;
    private FlickLexicon graph;
    Map<String,Integer> habits=Collections.emptyMap();

    FlickSearch(String raw,boolean ja,int[] evidence,boolean lite,boolean large,BooleanSupplier cancelled){
        this.raw=raw; this.ja=ja; n=raw.length();
        number=KeyErrors.hasNumber(raw);
        this.hints=evidence; this.cancelled=cancelled;
        this.lite=lite; this.large=!lite && large;
        this.cap=n<=3?10:n==4?(this.large?16:13):lite?14:n==5?(this.large?21:18):
                 this.large?(n>=8?28:24):n>=7?22:20;
        dp=new int[n+4][n+1]; source=raw.toCharArray();path=new char[n+3];
        costs=new int[n*256];
        for(int i=0;i<n;i++){
            char c=source[i];
            dp[0][i+1]=dp[0][i]+deletion(i);
            for(int j=ja?0x3041:97;j<=(ja?0x3096:122);j++)sub(i,c,(char)j);
            if(ja)sub(i,c,'ー');
        }
    }

    private void sub(int pos,char c,char alt){
        int d=FlickKeys.costOf(c,alt);
        if(d>0 && hints!=null && hints.length==n)
            d=Math.max(3,d-FlickEvidence.bonus(hints[pos],c,alt));
        costs[(pos<<8)+FlickKeys.id(alt)]=d;
    }
    private int deletion(int i) {
        return FlickKeys.digit(source[i]) ? 60 :
                i>0 && source[i]==source[i-1] ? 6 : 10;
    }

    private boolean stop(){return cancelled!=null && cancelled.getAsBoolean();}

    void dictionary(boolean dialect) {
        if(!number && !lite && !stop())shifted(dialect);
        if(ja && dialect) {
            zone=true;
            traverse(Regional.DATA,large?24000:12000);
            zone=false;
        }
        if(!stop())traverse(FlickLexicon.get(ja),lite?20000:large?115000:65000);
    }

    // Two adjoining taps may drift in the same physical direction while
    // the flick directions remain right. Test only those paired offsets,
    // without broadening the whole-word edit radius on short inputs.
    private static final int[] DELTAS={-1,1,-3,3};
    private void shifted(boolean dialect){
        FlickLexicon lex=FlickLexicon.get(ja);
        if(lex==null)return;
        FlickLexicon local=ja && dialect?Regional.DATA:null;
        char[] trial=source.clone();
        for(int i=0;i<n-1 && !stop();i++){
            char a=source[i],b=source[i+1];
            for(int delta:DELTAS){
                char[] left=FlickKeys.shifted(a,delta,ja);
                if(left==null)continue;
                char[] right=FlickKeys.shifted(b,delta,ja);
                if(right==null)continue;
                for(char x:left)for(char y:right){
                    trial[i]=x;trial[i+1]=y;
                    int t=lex.tier(trial);
                    boolean regional=local!=null && local.tier(trial)>0;
                    if(t==0 && !regional)continue;
                    int d=11+((FlickKeys.code(x)>>7)!=(FlickKeys.code(a)>>7)?2:0)
                            +((FlickKeys.code(y)>>7)!=(FlickKeys.code(b)>>7)?2:0);
                    if(hints!=null && hints.length==n)d-=Math.min(5,FlickEvidence.bonus(hints[i],a,x)
                            +FlickEvidence.bonus(hints[i+1],b,y));
                    String target=new String(trial);
                    if(regional)offer(target,2,d,0,true);
                    if(t>0 && (n>=4 || t>=3))offer(target,t,d,0,false);
                }
            }
            trial[i]=a;trial[i+1]=b;
        }
    }

    private void traverse(FlickLexicon lex,int limit){
        if(lex==null)return;
        graph=lex;remaining=limit;
        walk(lex.root,0);
    }
    private void walk(int node,int depth){
        int spec=graph.nodes[node],p=spec>>>11,stop=p+((spec>>>4)&127);
        // When the edit budget is spent, jump to the surviving exact
        // continuations. This skips the wide fan-out of most kana rows.
        if(stop-p>3 && depth>0){
            int[] prev=dp[depth];
            int min=INF,lo=Math.max(0,depth-2),hi=Math.min(n,depth+2);
            for(int j=lo;j<=hi;j++)min=Math.min(min,prev[j]);
            if(min>cap-(hints==null?4:3)){
                for(int j=lo;j<=hi && j<n;j++){
                    if(prev[j]>cap)continue;
                    char c=source[j];
                    boolean duplicate=false;
                    for(int k=lo;k<j;k++)if(prev[k]<=cap && source[k]==c)duplicate=true;
                    if(duplicate)continue;
                    int next=graph.next(node,c);
                    if(next>=0)branch(next,depth,c);
                }
                return;
            }
        }
        for(;p<stop && remaining>0;p++){
            int arc=graph.arcs[p],next=arc>>>8;
            branch(next,depth,(char)(graph.offset+(arc&255)));
        }
    }
    private void branch(int next,int depth,char c){
            if((++visits&511)==0 && stop()){remaining=0;return;}
            if(--remaining<=0){exhausted=true;return;}
            int row=depth+1;
            path[depth]=c;
            int best=advance(row,c);
            if(best>cap)return;
            int tier=graph.nodes[next]&15;
            if(tier!=0 && row>=3 && Math.abs(n-row)<=2 && dp[row][n]<=cap && dp[row][n]>0){
                int d=dp[row][n];
                // A complete prefix is normal while typing. Avoid turning it into
                // an unrelated suffix completion, especially on three-key drafts.
                if(!(row>n && prefix(n)) && (tier>1 || d<=(n<=4?10:n<=6?17:22)
                        || large && row==n+2 && d<=20))
                    offer(new String(path,0,row),tier,d,0,zone);
            }
            if(row<n+2 && row<24)walk(next,row);
    }

    private boolean prefix(int length){
        for(int i=0;i<length;i++)if(path[i]!=source[i])return false;
        return true;
    }
    // Only +/- two positions can contribute to a final result. Keep a
    // third column for the intervening row of an adjacent transposition.
    int advance(int row,char c){
        int[] now=dp[row], prev=dp[row-1];
        int start=Math.max(1,row-2), end=Math.min(n,row+2);
        int ins=row>1 && path[row-2]==c?8:10;
        now[0]=row<=2 ? prev[0]+ins : INF;
        if(start>1)now[start-1]=INF;
        if(end<n)now[end+1]=INF;
        int best=now[0],id=FlickKeys.id(c);
        for(int j=start;j<=end;j++){
            int v=Math.min(prev[j-1]+costs[((j-1)<<8)+id],Math.min(prev[j]+ins,now[j-1]+deletion(j-1)));
            if(row>1 && j>1 && c==source[j-2] && path[row-2]==source[j-1])
                v=Math.min(v,dp[row-2][j-2]+7);
            now[j]=v;
            if(v<best)best=v;
        }
        return best;
    }

    int distance(String word) {
        if(word==null || word.length()<3 || word.length()>24 || Math.abs(word.length()-n)>2)return INF;
        int i=0;
        for(;i<word.length();i++){
            char c=word.charAt(i);
            if(FlickKeys.code(c)==0 || FlickKeys.digit(c))return INF;
            path[i]=c;
            if(advance(i+1,c)>32)return INF;
        }
        return dp[i][n];
    }

    void personal(FlickHistory.Snapshot index){
        personal(index,null);
    }
    void personal(FlickHistory.Snapshot index,QwertyCorrection excludeRegional){
        if(index==null)return;
        if(!index.habits.isEmpty())habits=index.habits;
        int j=0;
        for(PersonalLexicon.Row row:index.words){
            if((j++&63)==0 && stop())return;
            String word=row.key;
            int d=distance(word);
            if(d<=0 || d>(row.count>=3 && n>=5?Math.max(cap,26):Math.min(cap,13)) ||
                    word.startsWith(raw))continue;
            if(ja && excludeRegional!=null && !excludeRegional.knownReading(word)
                    && (excludeRegional.regional.exact(word) || DialectTail.exact(excludeRegional,word)))continue;
            // Propose the reading. A stored surface is not evidence for swapping
            // the kanji of a different word in the current sentence.
            offer(word,2,d,row.count,false);
        }
    }
    private void offer(String word,int tier,int d,int count,boolean region){
        if(word.equals(raw))return;
        if(number) {
            int at=0;
            while(at<n && !FlickKeys.digit(source[at]))at++;
            // A number can only stand for its own cell or an adjoining
            // letter. Never drop a number by deleting the digit itself.
            if(word.length()==n && FlickKeys.distance(FlickKeys.key(source[at]),FlickKeys.key(word.charAt(at)))>1)return;
        }
        if(!ja && n<=4 && tier==1 && count==0 && d>8)return;
        if(region && !RegionalJapanese.INSTANCE.listed(word))tier=1;
        for(int i=0;i<size;i++)if(pool[i].equals(word)){
            distances[i]=Math.min(d,distances[i]);
            tiers[i]=Math.max(tier,tiers[i]);counts[i]=Math.max(counts[i],count);regions[i]|=region;
            scores[i]=prior(tiers[i],distances[i],counts[i],regions[i]);
            if(i==worst)worst();
            return;
        }
        float score=prior(tier,d,count,region);
        if(size>=ROOM && score<=scores[worst])return;
        int i=size<ROOM?size++:worst;
        scores[i]=score;pool[i]=word;tiers[i]=tier;distances[i]=d;counts[i]=count;regions[i]=region;
        if(size==ROOM)worst();
    }
    private void worst(){
        worst=0;
        for(int i=1;i<size;i++)if(scores[i]<scores[worst])worst=i;
    }
    static float prior(int tier,int distance,int count,boolean regional){
        return -distance+(tier==4?12:tier==3?8:tier==2?4:0)+(count>=3?10:count>=1?5:0)+(regional?2:0);
    }
    int habit(String word){
        if(habits.isEmpty() || number)return 0;
        int first=0,a=n,b=word.length();
        while(first<Math.min(a,b) && source[first]==word.charAt(first))first++;
        while(a>first && b>first && source[a-1]==word.charAt(b-1)){a--;b--;}
        if(a-first>2 || b-first>2)return 0;
        return habits.getOrDefault(raw.substring(first,a)+"|"+word.substring(first,b),0);
    }
    Match rank(String input,boolean neural){
        if(size==0 || stop())return null;
        int[] order={-1,-1,-1,-1};
        for(int i=0;i<size;i++){
            if(neural)scores[i]+=FlickRank.adjust(this,i);
            if(habit(pool[i])>=2)scores[i]+=6;
            for(int j=0;j<4;j++){
                int k=order[j];
                if(k<0 || scores[k]<scores[i] || scores[k]==scores[i] &&
                       (distances[k]>distances[i] || distances[k]==distances[i] && pool[k].compareTo(pool[i])>0)) {
                    for(int z=3;z>j;z--)order[z]=order[z-1];
                    order[j]=i;break;
                }
            }
        }
        String[] out=new String[4];
        for(int i=0;i<4 && order[i]>=0;i++)out[i]=FlickKeys.casing(input,pool[order[i]]);
        return new Match(out[0],out[1],out[2],out[3],false);
    }
}
