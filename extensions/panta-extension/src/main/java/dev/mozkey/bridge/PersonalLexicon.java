// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.QwertyCorrection.Language;
import dev.mozkey.bridge.QwertyCorrection.Match;
import dev.mozkey.bridge.meltype.RomajiDetector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * An aggregate dictionary, not an event stream. One record per word/reading, or
 * per explicitly resolved ambiguity. No application, time or neighbouring text.
 * The backing store uses opaque record IDs. A query touches a subset of entries.
 */
final class PersonalLexicon {
    static final int MAX=JapanesePrediction.MAX;
    private static final int QUERY_BUDGET=1200;
    static final int WORD=0, TAP=1, SWIPE=2;
    final FlickHistory flick=new FlickHistory();
    private final Map<String,Row> words=new HashMap<>(), preferences=new HashMap<>();
    private final Map<String,Integer> seen=new HashMap<>();
    private final Map<Integer,List<Spelling>> postings=new HashMap<>();
    // Endpoint buckets are only used for frequent readings in this in-memory
    // index. A disk lookup for an individual tap does not build them.
    private final boolean paths;
    private Map<Integer,List<JapanesePrediction.Entry>> gestures;
    PersonalLexicon(){ this(true); }
    PersonalLexicon(boolean paths){this.paths=paths;}
    private final long[] substitutions=new long[RomanNet.ALPHABET.length()*26];
    private final TapPatterns habits=new TapPatterns();
    private float[] adjustment;
    private boolean dirty;

    static final class Row {
        final String id;
        final int kind;
        final Language language;
        final String key, value;
        final int count;
        Row(String id,int kind,Language lang,String key,String value,int count) {
            this.id=id; this.kind=kind; this.language=lang;
            this.key=key; this.value=value; this.count=count;
        }
        String index() {
            return kind+":"+language.ordinal()+":"+key+(kind==WORD ? ":"+value : "");
        }
    }

    // Two unary count bits per letter. Additional repeats are ignored, so
    // a difference is a lower bound even for a long run of the same letter.
    private static long inventory(String text) {
        int once=0,twice=0;
        for(int i=0;i<text.length();i++) {
            int bit=1<<(text.charAt(i)-'a');
            twice|=once&bit;
            once|=bit;
        }
        return ((long)twice<<26)|once;
    }
    private static final class Spelling {
        final String keys, wordIndex;
        final long letters;
        long visited;
        Spelling(String keys,String index) {
            this.keys=keys; this.wordIndex=index;
            letters=inventory(keys);
        }
    }

    static String kana(String s) {
        if (s==null || s.isEmpty() || s.length()>MAX) return null;
        StringBuilder b=new StringBuilder();
        for (int i=0; i<s.length(); i++) {
            char c=s.charAt(i);
            if (c>='ァ' && c<='ヶ') c-=0x60;
            if (c=='ー' && i>0) {
                String prev=RomajiDetector.lettersForReading(b.toString(),false);
                if (prev==null || prev.isEmpty()) return null;
                int vowel="aiueo".indexOf(prev.charAt(prev.length()-1));
                if (vowel<0) return null;
                c="あいうえお".charAt(vowel);
            }
            if (c<'ぁ' || c>'ゖ') return null;
            b.append(c);
        }
        return b.toString();
    }

    private static boolean surface(Language lang,String s) {
        if (s==null || s.isEmpty() || s.length()>MAX) return false;
        for (int i=0; i<s.length(); i++) {
            char c=s.charAt(i);
            if (lang==Language.ENGLISH) {
                if (!(c>='A' && c<='Z' || c>='a' && c<='z')) return false;
            } else if (!(c>='ぁ' && c<='ゖ' || c>='ァ' && c<='ヶ' ||
                    c>='一' && c<='鿿' || c=='ー' || c=='々')) return false;
        }
        return true;
    }

    // A trigger must be a single, open spelling. Do not retain arbitrary Latin identifiers
    // or sequences of digits, even as a correction key.
    static String trigger(Language lang,String typed) {
        if (typed==null || typed.length()<3 || typed.length()>MAX) return null;
        boolean ja=lang==Language.JAPANESE;
        if (KeyErrors.hasNumber(typed)) return KeyErrors.mixedKeys(typed,ja,false);
        if (!ja) {
            if (!surface(lang,typed)) return null;
            for(int i=1;i<typed.length();i++) if (Character.isUpperCase(typed.charAt(i))) return null;
            return typed.toLowerCase(Locale.ROOT);
        }
        String normalized=RomajiDetector.normalizedReading(typed);
        if (normalized==null) normalized=kana(typed);
        if (normalized==null) return null;
        String raw=RomajiDetector.lettersForReading(normalized,false);
        return raw!=null && raw.length()<=MAX ? raw : null;
    }

    static Row word(Language lang,String reading,String value) {
        if (!surface(lang,value)) return null;
        String key=lang==Language.JAPANESE ? kana(reading) : value.toLowerCase(Locale.ROOT);
        if (key==null) return null;
        return new Row(null,WORD,lang,key,value,1);
    }

    static Row decision(Language lang,String source,String value,boolean glide) {
        String key=trigger(lang,source);
        if (key==null || !value.isEmpty() && !surface(lang,value)) return null;
        return new Row(null,glide ? SWIPE : TAP,lang,key,value,1);
    }

    /** Updates are serialized by the learning worker. Publish only after durable write. */
    synchronized Row merge(Row input) {
        Row old=(input.kind==WORD ? words : preferences).get(input.index());
        return aggregate(input,old);
    }

    static Row aggregate(Row input,Row old) {
        int n=old!=null && old.value.equals(input.value) ? old.count : 0;
        return new Row(old!=null ? old.id : UUID.randomUUID().toString(),input.kind,
            input.language,input.key,input.value,n==Integer.MAX_VALUE ? n : n+1);
    }

    synchronized void publish(Row row) {
        flick.publish(row);
        String index=row.index();
        if (row.kind!=WORD) {
            countSubstitutions(preferences.put(index,row),-1);
            countSubstitutions(row,1);
            return;
        }
        Row previous=words.put(index,row);
        String id=row.language.ordinal()+":"+row.key;
        int before=seen.getOrDefault(id,0);
        seen.put(id,Math.max(row.count,before));
        if(paths && row.language==Language.JAPANESE && row.key.length()>=4 && before<3 && row.count>=3) {
            String a=RomajiDetector.lettersForReading(row.key,false),b=RomajiDetector.lettersForReading(row.key,true);
            rememberPath(row.key,a);
            if(b!=null && !b.equals(a))rememberPath(row.key,b);
        }
        if (previous!=null) return;
        boolean ja=row.language==Language.JAPANESE;
        String a=ja ? RomajiDetector.lettersForReading(row.key,false) : row.key;
        index(row.language,a,index);
        if (ja) {
            String b=RomajiDetector.lettersForReading(row.key,true);
            if (b!=null && !b.equals(a)) index(row.language,b,index);
        }
    }

    private void rememberPath(String word,String keys) {
        if(keys==null || keys.length()<6 || keys.length()>22)return;
        for(int i=0;i<keys.length();i++)if(keys.charAt(i)<'a' || keys.charAt(i)>'z')return;
        if(gestures==null)gestures=new HashMap<>();
        int ends=26*(keys.charAt(0)-'a')+keys.charAt(keys.length()-1)-'a';
        gestures.computeIfAbsent(ends,k->new ArrayList<>()).add(new JapanesePrediction.Entry(word,keys,3));
    }

    // Copy only references to compatible entries. Shape matching then runs
    // outside the lock so a new tap does not wait for a long gesture.
    synchronized List<JapanesePrediction.Entry> paths(int starts,int ends) {
        if(gestures==null || starts==0 || ends==0)return null;
        List<JapanesePrediction.Entry> matches=null;
        while(starts!=0) {
            int first=Integer.numberOfTrailingZeros(starts);
            starts&=starts-1;
            for(int mask=ends;mask!=0;mask&=mask-1) {
                List<JapanesePrediction.Entry> group=gestures.get(26*first+Integer.numberOfTrailingZeros(mask));
                if(group==null)continue;
                if(matches==null)matches=new ArrayList<>(group.size());
                matches.addAll(group);
            }
        }
        return matches;
    }

    // Infer a confusion only from an unambiguous alignment. Never infer from
    // generated suggestions, glide traces, conversions to kanji, or kept originals.
    private void countSubstitutions(Row row,int sign) {
        if (row==null || row.kind!=TAP || row.language!=Language.JAPANESE) return;
        String reading=kana(row.value);
        if (reading==null) return;
        String key=row.key;
        String normal=RomajiDetector.lettersForReading(reading,false);
        String compact=RomajiDetector.lettersForReading(reading,true);
        if (key.equals(normal) || key.equals(compact)) return;
        // Prefer a shorter explanation in either spelling before inferring
        // a two-key omission, even if the longer spelling also fits.
        if (normal!=null && normal.length()<=key.length()+1 && habits.update(key,normal,sign) ||
                compact!=null && compact.length()<=key.length()+1 &&
                        !compact.equals(normal) && habits.update(key,compact,sign)) {
            dirty=true;
            return;
        }
        for (int variant=0;variant<2;variant++) {
            String target=variant==0 ? normal : compact;
            if (target==null || target.length()!=key.length()) continue;
            int errors=0;
            for (int i=0;i<key.length();i++) {
                char x=key.charAt(i), y=target.charAt(i);
                if (x==y) continue;
                if (y<'a' || y>'z' || (KeyErrors.digit(x) ?
                        KeyErrors.verticalCost(x,y)==KeyErrors.FAR :
                        x<'a' || x>'z' || QwertyCorrection.NEIGHBORS[x-'a'].indexOf(y)<0)) {
                    errors=-1;
                    break;
                }
                errors++;
            }
            if (errors==0) return;
            if (errors<0 || errors>3) continue;
            for (int i=0;i<key.length();i++) {
                char x=key.charAt(i), y=target.charAt(i);
                if (x==y) continue;
                // One letter-pair vote per distinct source spelling. Choosing
                // the same word again may promote that word locally, but is
                // not independent evidence for changing unrelated words.
                boolean duplicate=false;
                for(int j=0;j<i;j++) if(key.charAt(j)==x && target.charAt(j)==y) {
                    duplicate=true;
                    break;
                }
                if(!duplicate) substitutions[RomanNet.ALPHABET.indexOf(x)*26+y-'a']+=
                        (long)sign*(KeyErrors.digit(x) ? row.count : 1);
            }
            dirty=true;
            return;
        }
        if (normal!=null && normal.length()==key.length()+2 && habits.update(key,normal,sign) ||
                compact!=null && compact.length()==key.length()+2 &&
                        !compact.equals(normal) && habits.update(key,compact,sign))dirty=true;
    }

    /** Smoothed logit adjustment shared by different words. Publish immutable snapshots. */
    synchronized float[] bias() {
        if (!dirty) return adjustment;
        float[] next=null;
        for (int s=0;s<substitutions.length;s+=26) {
            long total=0;
            for (int i=s;i<s+26;i++) total+=substitutions[i];
            for (int i=s;i<s+26;i++) {
                long count=substitutions[i];
                if (count<2) continue;
                if (next==null) next=new float[substitutions.length];
                next[i]=(float)Math.min(1.75,1.3*Math.log1p(count)*count/(total+1.0));
            }
        }
        dirty=false;
        return adjustment=habits.snapshot(next);
    }

    private static int gram(Language lang,String s,int i,int size) {
        int value=lang.ordinal()+1;
        for (int j=i;j<i+size;j++) {
            char c=s.charAt(j);
            if (c<'a' || c>'z') return -1;
            value=value*26+c-'a';
        }
        return value;
    }

    private void index(Language lang,String keys,String id) {
        if (keys==null || keys.length()<3 || keys.length()>MAX) return;
        Spelling word=new Spelling(keys,id);
        Set<Integer> distinct=new HashSet<>();
        for (int width=2;width<=4;width+=2) for(int i=0;i+width<=keys.length();i++) {
            int p=gram(lang,keys,i,width);
            if (distinct.add(p)) postings.computeIfAbsent(p,unused -> new ArrayList<>()).add(word);
        }
    }

    synchronized int size() { return words.size(); }
    synchronized int preferences() { return preferences.size(); }

    synchronized boolean decided(Language lang,String keys) {
        return preferences.containsKey(TAP+":"+lang.ordinal()+":"+keys);
    }

    private static String casing(Language lang,String text,String word) {
        if (lang==Language.ENGLISH && Character.isUpperCase(text.charAt(0)) &&
                word.equals(word.toLowerCase(Locale.ROOT))) return Character.toUpperCase(word.charAt(0))+word.substring(1);
        return word;
    }

    private static Match promote(String word,Match fallback,boolean auto) {
        String second=fallback==null ? null : word.equals(fallback.value) ? fallback.alternative : fallback.value;
        String reserve=fallback==null ? null : word.equals(fallback.value) || word.equals(fallback.alternative)
                ? fallback.reserve : fallback.alternative;
        return new Match(word,second,reserve,auto);
    }

    synchronized Match suggest(QwertyCorrection model,Language lang,String text,Match base,boolean glide) {
        if (words.isEmpty() && preferences.isEmpty()) return base;
        String keys=trigger(lang,text);
        if (keys==null) return base;
        boolean digit=KeyErrors.hasNumber(keys);
        Row vote=preferences.get((glide ? SWIPE : TAP)+":"+lang.ordinal()+":"+keys);
        if (vote!=null) {
            if (vote.value.isEmpty()) return base==null ? null :
                    new Match(base.value,base.alternative,base.reserve,false);
            // A glide's reading can fit different paths: retain the geometric evidence.
            if (!glide || base!=null && vote.value.equals(base.value))
                return promote(casing(lang,text,vote.value),base,!digit && vote.count>=2 &&
                        (lang!=Language.JAPANESE || !model.regional.exact(vote.value)
                                && !DialectTail.exact(model,vote.value)));
        }
        if (glide || keys.length()<4) return base;
        boolean ja=lang==Language.JAPANESE;
        String canonical=ja ? kana(text) : keys;
        int original=canonical==null ? 0 : seen.getOrDefault(lang.ordinal()+":"+canonical,0);
        if (original>=2) return null;
        if (original==1) return base==null ? null : new Match(base.value,base.alternative,base.reserve,false);
        if (!digit && (ja ? model.knownReading(text) || model.englishWord(keys) : model.englishWord(keys))) return base;
        // A fully formed compound deserves the same protection as in the
        // general model. Explicit user preferences have already been tried.
        boolean intact=ja && canonical!=null;
        boolean phrase=intact && (model.shortCompound(text) || model.compoundReading(text) ||
                model.modifierPhrase(text));
        KeyErrors.Picks picks=new KeyErrors.Picks();
        int[][] buf=new int[3][MAX+1];
        scan(lang,keys,digit,picks,buf,intact,phrase);
        if (ja) {
            String compact=digit ? KeyErrors.mixedKeys(text,true,true) : RomajiDetector.lettersForReading(text,true);
            if (compact!=null && !compact.equals(keys)) scan(lang,compact,digit,picks,buf,intact,phrase);
        }
        if (picks.first==null) return base;
        String first=casing(lang,text,picks.first);
        if (first.equals(text)) return base;
        if (base==null) return new Match(first,picks.second==null ? null : casing(lang,text,picks.second),false);
        String second=picks.second==null?null:casing(lang,text,picks.second);
        if (first.equals(base.value)) {
            if(second==null || second.equals(text) || second.equals(base.alternative))return base;
            if(base.alternative==null)return new Match(base.value,second,base.confident);
            return base.reserve!=null ? base : new Match(base.value,base.alternative,second,base.confident);
        }
        if (base.confident || picks.best>12 || picks.next-picks.best<4) {
            if(base.alternative==null) {
                if(base.value.equals(second) || text.equals(second))second=null;
                // A well-established user spelling and the ordinary model
                // can both be plausible. Never silently choose between them.
                return new Match(base.value,first,second,base.confident && picks.best>8);
            }
            if(base.reserve==null && !first.equals(base.alternative))
                return new Match(base.value,base.alternative,first,base.confident);
            return base;
        }
        return promote(first,base,false);
    }

    private long round;

    // The hot dictionary is locked for the duration of one query. Marking
    // candidates in-place avoids allocating up to 1,200 hash entries per key.
    private void scan(Language lang,String keys,boolean digit,KeyErrors.Picks out,int[][] buf,boolean intact,boolean phrase) {
        int n=keys.length();
        if (n<4 || n>MAX) return;
        List<List<Spelling>> buckets=new ArrayList<>();
        for (int width=4;width>=2;width-=2) for (int i=0; i+width<=n; i++) {
            List<Spelling> found=postings.get(gram(lang,keys,i,width));
            if (found!=null) buckets.add(found);
        }
        buckets.sort((a,b)->Integer.compare(a.size(),b.size()));
        long token=++round;
        long bits=digit?0:inventory(keys);
        int tested=0,visits=0;
        for (List<Spelling> group:buckets) {
            for (Spelling w:group) {
                if (++visits>4*QUERY_BUDGET || tested>=QUERY_BUDGET) return;
                int m=w.keys.length();
                if (n-m>2 || m-n>4 || w.visited==token) continue;
                w.visited=token;
                tested++;
                if(w.keys.equals(keys))continue;
                int net=m-n;
                int missing=digit ? 0 : Long.bitCount(w.letters&~bits);
                int extra=digit ? 0 : Long.bitCount(bits&~w.letters);
                int floor=net>=0 ? net*10 + 8*Math.max(missing-net,extra) :
                        -net*7 + 8*Math.max(extra+net,missing);
                // A vowel omission or a hand offset can be cheaper than
                // ordinary independent edits. The special checks are linear.
                int special=KeyErrors.FAR;
                if(!digit && net==0)special=KeyErrors.drift(keys,w.keys);
                else if(!digit && net>=2 && extra==0)special=KeyErrors.vowels(keys,w.keys);
                if(!digit && floor>34 && special>34)continue;
                Row row=words.get(w.wordIndex);
                int limit=n<=5 ? 10 : n<=7 ? 20 : 27;
                if (row.count>=3 && n>=6)limit+=7;
                if (!digit && !phrase && row.count>=3 && n>=7 && m>=10)limit=Math.max(limit,30);
                // A digit always has to stand for a neighbouring top-row key.
                // For non-numeric, repeated longer words both a missed and an
                // extra tap can occur within the same composition.
                boolean combine=!digit && !phrase && row.count>=3 && n>=7 && m>=7;
                int cost=KeyErrors.FAR;
                if(digit || floor<=limit) {
                    int threshold=intact && row.count<8 && n<10 ? Math.min(limit,20) : limit;
                    if(combine && floor<=threshold)
                        cost=JapanesePrediction.distance(keys,w.keys,threshold,buf,QwertyCorrection.NEIGHBORS);
                    if(!combine || cost>threshold && threshold<limit) {
                        if(!digit && n>m)cost=KeyErrors.gaps(w.keys,keys,QwertyCorrection.NEIGHBORS,limit,buf);
                        else cost=KeyErrors.gaps(keys,w.keys,QwertyCorrection.NEIGHBORS,limit,buf);
                    }
                }
                cost=Math.min(cost,special);
                if (cost<=0 || cost>limit) continue;
                int weight=Math.min(9,31-Integer.numberOfLeadingZeros(row.count));
                out.add(row.value,cost-weight*2);
            }
        }
    }
}
