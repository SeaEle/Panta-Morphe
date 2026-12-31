// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.RomajiDetector;
import java.util.*;
import static dev.mozkey.bridge.QwertyCorrection.Match;

/** One pool for all regional spellings. No location lookup or regional weight. */
final class RegionalJapanese {
    static final String OFF="off", ALL="all";
    static final RegionalJapanese INSTANCE=new RegionalJapanese();
    final Set<String> words=new HashSet<>();
    private final Set<String> expressions=new HashSet<>();
    private final Set<String> headwords=new HashSet<>();
    private final Map<String,String> prolonged=new HashMap<>(), doubleN=new HashMap<>();
    private final Map<Integer,List<JapanesePrediction.Entry>> buckets=new HashMap<>();
    private final Map<Integer,List<JapanesePrediction.Entry>> gestures=new TreeMap<>();
    private final Map<Integer,List<JapanesePrediction.Entry>> listed=new HashMap<>();

    private RegionalJapanese() {
        for (String group:RegionalWords.GROUPS)
            Collections.addAll(words,group.split(" "));
        for (String group:RegionalExpansion.ADDED) Collections.addAll(words,group.split(" "));
        headwords.addAll(words);
        for (String group:RegionalExpansion.SPOKEN) Collections.addAll(words,group.split(" "));
        expressions.addAll(words);
        for (String group:RegionalExpansion.FORMS) Collections.addAll(words,group.split(" "));
        // Productive endings shared across regions. The same roots, weights
        // and limits apply to every ending, independently of the group order.
        String[] roots="いく くる かえる まつ ねる たべる みる のむ おくる やる とる おる する でる かう いえる できる あそぶ あう きく".split(" ");
        for (String ending:"べ べさ べよ べな べか だべ っぺ んべ んさ んよ じゃん じゃんね んだわ だら ら ずら だに に で が がよ がや がやき き きね きに けん けえ け んや んやで んやろ んやね んか んけ んちゃう でよ げん ちゃ っちゃ けどな ちや ろう ろうか やろ じゃろ だがね ばい たい と とね っちゃが さー".split(" "))
            for (String v:roots) words.add(v+ending);
        for (String root:"なに なん いまなに いまなん きょうなに きょうなん".split(" "))
            for (String end:"してんの してんねん してるん してはるん しとるん しとん しょん しよん しよるん しとう しちょる しちょん しゆうが しよっと しようと しとるが".split(" "))
                words.add(root+end);
        // Continuative stem and the form before -te/-de. Never exchange
        // actions in progress and resulting states as equivalent readings.
        for (String pair:"し:し き:き いき:いっ かえり:かえっ まち:まっ はしり:はしっ み:み たべ:たべ ね:ね おき:おき のみ:のん* よみ:よん* あそび:あそん* はなし:はなし きき:きい もち:もっ かき:かい つき:つい いそぎ:いそい* しごとし:しごとし べんきょうし:べんきょうし やり:やっ あつまり:あつまっ つくり:つくっ ふり:ふっ".split(" ")) {
            String[] parts=pair.split(":");
            String stem=parts[0], done=parts[1].replace("*","");
            for(String suffix:"よる よった よるん よん よんで よると ゆう ゆうが ゆうき ゆうがよ よったが はる はります よります なはれ んさい まっし".split(" ")) words.add(stem+suffix);
            String ending=parts[1].endsWith("*") ? "じゅう じょる じょった どる どった どん でんねん でるべ でるっちゃ でるさ でるずら でるら でんの でるん でるけん でんだべ" :
                    "ちゅう ちょる ちょった とる とった とう てんねん てるべ てるっちゃ てるさ てるずら てるら てんの てるん てるけん てんだべ";
            for(String suffix:ending.split(" ")) words.add(done+suffix);
        }
        for(String word:new TreeSet<>(words)) index(word);
    }

    // Long vowels can be typed on the all-letter plane or traced by
    // staying on a vowel. Keep the listed spelling as a manual choice.
    static String expanded(String word) {
        if (word==null || word.indexOf('ー')<0) return word;
        if (word.length()>32) return null;
        StringBuilder text=new StringBuilder(word);
        for(int i=0;i<text.length();i++) {
            if (text.charAt(i)!='ー') continue;
            if (i==0) return null;
            String keys=RomajiDetector.lettersForReading(text.substring(0,i),false);
            if (keys==null || keys.isEmpty()) return null;
            int vowel="aiueo".indexOf(keys.charAt(keys.length()-1));
            if (vowel<0) return null;
            text.setCharAt(i,"あいうえお".charAt(vowel));
        }
        return text.toString();
    }

    static String spelling(String text,boolean compact) {
        text=expanded(text);
        if (text==null) return null;
        if (text.endsWith("っ")) {
            String stem=RomajiDetector.lettersForReading(text.substring(0,text.length()-1),compact);
            return stem==null ? null : stem+(compact ? "ltu" : "xtu");
        }
        return RomajiDetector.lettersForReading(text,compact);
    }

    Match sameKeys(String text,TouchEvidence taps) {
        if (text==null || text.length()>28 || taps==null) return null;
        String lengthened=taps.repeatedVowel() ? prolonged.get(text) : null;
        if (lengthened==null && (!taps.ambiguousN() || text.indexOf('ん')<0)) return null;
        for(int k=0;k<2;k++) {
            String keys=RomajiDetector.lettersForReading(text,k!=0);
            if (lengthened!=null && taps.matchesRepeat(keys)) return new Match(lengthened,false);
            if (taps.matchesN(keys)) {
                String word=doubleN.get(keys);
                if (word!=null && !word.equals(text)) return new Match(word,false);
            }
        }
        return null;
    }

    private void index(String word) {
        String text=expanded(word);
        if (text==null) return;
        if (!word.equals(text) && expressions.contains(word)) prolonged.putIfAbsent(text,word);
        String a=spelling(text,false);
        String b=spelling(text,true);
        add(word,a);
        if (b!=null && !b.equals(a)) add(word,b);
    }

    private void add(String word,String keys) {
        if (keys==null || keys.length()<3 || keys.length()>28) return;
        for(int i=0;i<keys.length();i++) if(keys.charAt(i)<'a'||keys.charAt(i)>'z') return;
        if (keys.contains("nn") && expressions.contains(word)) doubleN.putIfAbsent(keys,word);
        // When a repeated vowel produces the same line as a single vowel,
        // prefer an independent headword over a mechanically extended form.
        JapanesePrediction.Entry entry=new JapanesePrediction.Entry(word,keys,headwords.contains(word)?0:1);
        buckets.computeIfAbsent(keys.length(),i->new ArrayList<>()).add(entry);
        int pair=(keys.charAt(0)-'a')*26+keys.charAt(keys.length()-1)-'a';
        gestures.computeIfAbsent(pair,i->new ArrayList<>()).add(entry);
        if (expressions.contains(word)) listed.computeIfAbsent(keys.length(),i->new ArrayList<>()).add(entry);
    }

    boolean exact(String text) { return words.contains(text); }
    boolean listed(String text) { return expressions.contains(text); }

    Match lookup(String text) { return lookup(text,null); }

    Match lookup(String text,String other) {
        if (text==null || text.length()<3 || text.length()>24) return null;
        String plain=expanded(text);
        if (plain==null) return null;
        String s=KeyErrors.hasNumber(plain)?KeyErrors.mixedKeys(plain,true,false):RomajiDetector.normalizedReading(plain);
        if (s==null) return null;
        // A third tap of a doubled consonant is displayed as two っ.
        // Only undo the repetition if it restores a complete expression.
        int repeat=s.indexOf("っっ");
        if (repeat>=0) {
            String reduced=s.substring(0,repeat)+s.substring(repeat+1);
            return exact(reduced) ? new Match(reduced,false) : null;
        }
        String keys=KeyErrors.hasNumber(text)?s:RomajiDetector.lettersForReading(s,false);
        if (keys==null || keys.length()<5 || keys.length()>28) return null;
        String alt=KeyErrors.hasNumber(text)?KeyErrors.mixedKeys(plain,true,true):RomajiDetector.lettersForReading(s,true);
        KeyErrors.Picks picks=new KeyErrors.Picks();
        int[][] work=new int[3][33];
        scan(text,keys,picks,work);
        if (alt!=null && !alt.equals(keys)) scan(text,alt,picks,work);
        // In a crowded draft a listed form competes only for the
        // second, not-yet-displayed slot. Never displace an exact word.
        if (other!=null) {
            if (picks.best>18 || !expressions.contains(picks.first)) return null;
            if (picks.best>11 && !KeyErrors.hasNumber(text)) {
                for(int k=0;k<2;k++) {
                    String out=RomajiDetector.lettersForReading(other,k==1);
                    String in=k==1 ? alt : keys;
                    if (out==null || in==null || out.length()>32 || in.length()>32) continue;
                    if (JapanesePrediction.distance(in,out,11,work,QwertyCorrection.NEIGHBORS)<=11)
                        return null;
                }
            }
        }
        return picks.offer();
    }

    private void scan(String text,String keys,KeyErrors.Picks picks,int[][] work) {
        int n=keys.length();
        if (n<5 || n>28) return;
        boolean number=KeyErrors.hasNumber(keys);
        int bits=JapanesePrediction.mask(keys);
        boolean partial=number;
        for(int i=0;i<text.length();i++) {
            char c=KeyErrors.narrow(text.charAt(i));
            if (c>='a' && c<='z') partial=true;
        }
        int limit=n<10 ? 18 : 20;
        for (int len=n-1;len<=n+2;len++) {
            List<JapanesePrediction.Entry> list=buckets.get(len);
            if (list==null) continue;
            for(int j=0;j<list.size();j++) {
                JapanesePrediction.Entry e=list.get(j);
                int cap=limit;
                if (Integer.bitCount(bits & ~e.letters)>cap/8 ||
                        Integer.bitCount(e.letters & ~bits)>cap/8 ||
                        e.word.equals(text)) continue;
                if (e.keys.startsWith(keys)) {
                    // A single trailing letter can finish a pending syllable.
                    // Leave an already complete kana prefix unaltered.
                    if (partial && len==n+1 && expressions.contains(e.word)) picks.add(e.word,11);
                    continue;
                }
                int d=number ? KeyErrors.gaps(keys,e.keys,QwertyCorrection.NEIGHBORS,cap,work) :
                        JapanesePrediction.distance(keys,e.keys,cap,work,QwertyCorrection.NEIGHBORS);
                if (d>cap || d==0 || d>=20 && n==len) continue;
                boolean original=expressions.contains(e.word);
                // Loosen two-error matching on partial syllables and longer
                // readings. Generated endings retain the narrower old limits.
                if (d>10 && (!original && (n<7 || !sharesEnd(keys,e.keys)) ||
                        original && n<7 && !partial && !sharesEnd(keys,e.keys))) continue;
                if (n<7 && !original && e.keys.charAt(0)!=keys.charAt(0)) continue;
                // A long mark is a legitimate spelling, but at equal edit
                // distance prefer a literal sequence of unaccented vowels.
                boolean lostLong=d>10 && e.keys.length()<n && e.word.indexOf('ー')>=0 && !longVowel(keys);
                picks.add(e.word,d+e.prior+(original ? 0 : 2)+(lostLong ? 2 : 0));
            }
        }
    }
    private static boolean longVowel(String keys) {
        for (int j=1;j<keys.length();j++)
            if (keys.charAt(j)==keys.charAt(j-1) && "aiueo".indexOf(keys.charAt(j))>=0) return true;
        return false;
    }

    // Positive evidence of missing letters: the remaining taps must appear
    // unchanged and in order. Never apply this to generated ending patterns.
    private static boolean subsequence(String in,String word) {
        int i=0;
        for(int j=0;j<word.length() && i<in.length();j++)
            if(in.charAt(i)==word.charAt(j)) i++;
        return i==in.length();
    }

    // Competing everyday and regional spellings are manual choices. The
    // candidate that was previously visible keeps its place in the strip.
    Match protectAuto(String text,Match normal) {
        String plain=RomajiDetector.normalizedReading(text);
        if (plain==null) return normal;
        String a=RomajiDetector.lettersForReading(plain,false);
        String b=RomajiDetector.lettersForReading(plain,true);
        KeyErrors.Picks picks=new KeyErrors.Picks();
        inspect(plain,a,normal,picks,true);
        if (b!=null && !b.equals(a)) inspect(plain,b,normal,picks,true);
        if (picks.first==null) return normal;
        return new Match(normal.value,normal.alternative==null ? picks.first : normal.alternative,false);
    }

    Match fill(QwertyCorrection model,String text,String verified,Match base,boolean deep) {
        if (text==null || text.length()<3 || text.length()>24 || exact(text) ||
                base!=null && (base.reserve!=null || base.confident || !deep && base.alternative!=null) ||
                model.shortCompound(text) || model.compoundReading(text) || model.modifierPhrase(text)) return base;
        String plain=RomajiDetector.normalizedReading(text);
        if(plain==null) return base;
        String keys=verified!=null ? verified : RomajiDetector.lettersForReading(plain,false);
        if(keys==null || model.englishWord(keys)) return base;
        KeyErrors.Picks picks=new KeyErrors.Picks();
        inspect(plain,keys,base,picks,false);
        Match hit=picks.offer();
        if(hit==null) return base;
        if(base==null) return hit;
        if(base.alternative==null) return new Match(base.value,hit.value,false);
        return new Match(base.value,base.alternative,hit.value,false);
    }

    private void inspect(String text,String keys,Match base,KeyErrors.Picks out,boolean protect) {
        if (keys==null || keys.length()<4 || keys.length()>25) return;
        int n=keys.length();
        boolean partial=false;
        for(int i=0;i<text.length();i++) if (text.charAt(i)>='a' && text.charAt(i)<='z') partial=true;
        int limit=protect ? (n>=8 ? 18 : 10) : n<5 ? 10 : 18;
        int bits=JapanesePrediction.mask(keys);
        int[][] work=null;
        for(int len=n-1;len<=n+2;len++) {
            List<JapanesePrediction.Entry> list=listed.get(len);
            if (list==null) continue;
            for(int j=0;j<list.size();j++) {
                JapanesePrediction.Entry e=list.get(j);
                if(e.word.equals(text) || base!=null && (e.word.equals(base.value) ||
                        !protect && e.word.equals(base.alternative))) continue;
                if(Integer.bitCount(bits&~e.letters)>limit/8 || Integer.bitCount(e.letters&~bits)>2) continue;
                int cost;
                if (len>n && subsequence(keys,e.keys)) {
                    if (!protect && e.keys.startsWith(keys) && (n<5 || len==n+2 && n<6)) continue;
                    if (len==n+2 && n<5) continue;
                    cost=(len-n)*10;
                } else {
                    if (len==n+2 || n<5 && !partial && !protect) continue;
                    if(work==null)work=new int[3][33];
                    cost=JapanesePrediction.distance(keys,e.keys,limit,work,QwertyCorrection.NEIGHBORS);
                    if(cost==0 || cost>limit ||
                            !protect && n<=5 && cost>10 && !partial && !sharesEnd(keys,e.keys)) continue;
                }
                if (cost>10 && e.word.indexOf('ー')>=0 && !longVowel(keys)) cost+=2;
                // Two internal omissions with both ends anchored preserve
                // all observed taps. Prefer them to replacing an initial
                // consonant to get a less specific transcript spelling.
                if(len==n+2 && keys.charAt(0)==e.keys.charAt(0) &&
                        keys.charAt(n-1)==e.keys.charAt(len-1)) cost-=2;
                out.add(e.word,cost+2*e.prior);
            }
        }
    }

    // The original chip order is final. Recover a missing alternative in
    // the last slot only if it explains the taps, including omissions that
    // collapse an entire syllable into another valid kana.
    Match reserve(QwertyCorrection model,String typed,TouchEvidence touch,Match result,
                  java.util.function.BooleanSupplier cancelled) {
        if(!touch.hasLength() || typed==null || typed.length()>22 || KeyErrors.hasNumber(typed)
                || model.compoundReading(typed) || model.shortCompound(typed) || model.modifierPhrase(typed))
            return result;
        String plain=RomajiDetector.normalizedReading(typed);
        if(plain==null)return result;
        String keys=RomajiDetector.lettersForReading(plain,false);
        if(keys==null)return result;
        if(!touch.compatible(keys))keys=new TouchModel().spelling(plain,touch,keys);
        if(keys==null || keys.length()<5 || keys.length()>22 || model.englishWord(keys))return result;
        int kana=0;
        for(int i=0;i<typed.length();i++)if(typed.charAt(i)>='ぁ' && typed.charAt(i)<='ゖ')kana++;
        if(kana<2)return result;
        int n=keys.length(),mask=JapanesePrediction.mask(keys);
        KeyErrors.Picks picks=new KeyErrors.Picks();
        int[][] dp=null;
        for(int len=n-1;len<=n+2;len++){
            if(cancelled!=null && cancelled.getAsBoolean())return result;
            List<JapanesePrediction.Entry> row=listed.get(len);
            if(row==null)continue;
            for(int j=0;j<row.size();j++){
                JapanesePrediction.Entry e=row.get(j);
                if(e.prior!=0 || Integer.bitCount(mask&~e.letters)>2 ||
                        Integer.bitCount(e.letters&~mask)>2 || !sharesEnd(keys,e.keys) &&
                        (keys.charAt(0)!=e.keys.charAt(0)||keys.charAt(n-1)!=e.keys.charAt(len-1)))continue;
                if(result!=null && (e.word.equals(result.value)||e.word.equals(result.alternative)||
                        e.word.equals(result.reserve)))continue;
                int cost;
                if(len>n && subsequence(keys,e.keys)){
                    if(e.keys.startsWith(keys) && (n<6 || len>n+1))continue;
                    cost=10*(len-n);
                }else{
                    if(len==n+2 || n<6 && result==null)continue;
                    if(dp==null)dp=new int[3][33];
                    cost=JapanesePrediction.distance(keys,e.keys,18,dp,QwertyCorrection.NEIGHBORS);
                    if(cost==0 || cost>18)continue;
                }
                picks.add(e.word,cost);
            }
        }
        if(picks.first!=null && (result!=null || picks.best<=10 || n>=6)){
            result=DialectTail.append(result,picks.first);
            if(picks.next<=picks.best+4)result=DialectTail.append(result,picks.second);
        }
        if(result!=null && result.extra!=null)return result;
        Match suffix=DialectTail.suggest(model,typed,false,keys);
        if(suffix!=null){
            result=DialectTail.append(result,suffix.value);
            result=DialectTail.append(result,suffix.alternative);
        }
        return result;
    }

    private static boolean sharesEnd(String a,String b) {
        return a.regionMatches(0,b,0,2) || a.regionMatches(a.length()-2,b,b.length()-2,2);
    }
    void missing(String keys,KeyErrors.Picks picks,int penalty) {
        List<JapanesePrediction.Entry> list=buckets.get(keys.length()+1);
        if (list==null) return;
        for(int i=0;i<list.size();i++) {
            JapanesePrediction.Entry e=list.get(i);
            int at=0;
            while (at<keys.length() && e.keys.charAt(at)==keys.charAt(at)) at++;
            if (at<keys.length() && e.keys.regionMatches(at+1,keys,at,keys.length()-at))
                picks.add(e.word,penalty);
        }
    }

    void compare(JapaneseGlide path) {
        // Exactly the endpoint rejection used by JapaneseGlide.compare.
        // Avoid walking every regional spelling on every finished trace.
        for (Map.Entry<Integer,List<JapanesePrediction.Entry>> group:gestures.entrySet()) {
            int pair=group.getKey();
            if (path.endpoints(pair/26,pair%26)<=2.4f) path.compare(group.getValue());
        }
    }
}
