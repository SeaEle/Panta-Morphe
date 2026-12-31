// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.QwertyCorrection.Match;
import dev.mozkey.bridge.meltype.RomajiDetector;
import java.util.*;

/**
 * Repair just the ending of a known reading. Never substitute a standard
 * translation or infer location. Forms are productive spelling hypotheses,
 * not a morphosyntactic or geographical classification of the speaker.
 */
final class DialectTail {
    private static final String VERBS="うくぐすつぬぶむる";
    private static final String ATTRIBUTIVE=VERBS+"い";
    private static final class Form {
        final String text,keys,following;
        Form(String text,String following){
            this.text=text;this.following=following;
            this.keys=RegionalJapanese.spelling(text,false);
        }
        boolean accepts(char prev){return following==null || following.indexOf(prev)>=0;}
    }
    private static void put(List<Form> all,String allowed,String group){
        for(String item:group.split(" "))all.add(new Form(item,allowed));
    }
    private static final Form[] ALL;
    private static final Map<Character,List<Form>> END=new HashMap<>();
    static{
        List<Form> forms=new ArrayList<>();
        put(forms,ATTRIBUTIVE,"べさ べや べよ べな べか べした べっちゃ んだべ んだべな んだべか んだべさ んだば んだが んだず っぺよ っぺな っしょ っしょや っしょね っちゃ っちゃね っちゃが っちゃけど");
        put(forms,ATTRIBUTIVE,"ずら だら じゃんか じゃんね だらあ だに だがね だがや だもんで もんで もんだで じゃんけ んさ んだわ んやに げん げんて げんよ がいね がやけど がやね がやちゃ がやぜ がけ んやざ");
        put(forms,ATTRIBUTIVE,"んや んよ んやで んやろ んやね んやな んやわ んやけど んやった んやったら んちゃう んちゃうか んやんか んやんな んやから さかい さかいに やんか んかいな ねんけど んどす んやして やろか んとちゃう");
        put(forms,ATTRIBUTIVE,"けん けんね けんの けんな けんよ けんが けえ けえね けえのう けーね けんど んじゃ んじゃね んじゃけど んじゃけえ んじゃけん じゃろ じゃろう んよね んよな きね きに がよ がや がやき がぜ がかえ けんどね");
        put(forms,VERBS,"ばい ばってん とよ とね とやろ とやろか とばい とたい とかね っちゃん っちゃんね とじゃ とじゃが っちゃけん さー さあ さーね");
        put(forms,null,"だべさ だべな だべか だべや だっちゃ だっぺ だっぺよ だすな だはんで だばって だっけさ だんべ だんべえ だがね だわね だがや だもんで だにね だらね なんだべ なんだば だっしょ");
        put(forms,null,"やねん やねんけど やんか やんな やんね やろな やさかい やからな やけどな やったん やったんや なんや なんやろ なんやね なんやけど なんじゃ なんじゃけえ なんじゃけん なんよ じゃろうね じゃけぇ じゃけん じゃけえ じゃけー じゃがね やけん やけんね やきね やがね やっちゃ やっちゃね っちゃんね さーね やいびーん");
        ALL=forms.toArray(new Form[0]);
        for(Form f:ALL)END.computeIfAbsent(f.text.charAt(f.text.length()-1),v->new ArrayList<>()).add(f);
    }

    private static boolean root(QwertyCorrection m,String word,int cut){
        if(cut<3 || cut>16)return false;
        for(int i=0;i<cut;i++){
            char c=word.charAt(i);
            if((c<'ぁ' || c>'ゖ') && c!='ー')return false;
        }
        String prefix=word.substring(0,cut);
        return m.knownReading(prefix) || m.regional.listed(prefix);
    }
    static boolean exact(QwertyCorrection m,String word){
        if(word==null || word.length()<5 || word.length()>24)return false;
        List<Form> list=END.get(word.charAt(word.length()-1));
        if(list==null)return false;
        for(int i=0;i<list.size();i++){
            Form f=list.get(i);
            int cut=word.length()-f.text.length();
            if(cut>=3 && word.endsWith(f.text) && f.accepts(word.charAt(cut-1)) && root(m,word,cut))return true;
        }
        return false;
    }

    private static int keypad(String a,String b){
        int n=a.length(),m=b.length();
        if(Math.abs(n-m)>1 || n<2 || b.startsWith(a))return 50;
        int j=0;
        while(j<Math.min(m,n) && a.charAt(j)==b.charAt(j))j++;
        if(n<m)return n>=3 && a.regionMatches(j,b,j+1,n-j)?10:50;
        if(n>m)return b.regionMatches(j,a,j+1,m-j)?10:50;
        if(j+1<n && a.charAt(j)==b.charAt(j+1) && a.charAt(j+1)==b.charAt(j) &&
                a.regionMatches(j+2,b,j+2,n-j-2))return 7;
        if(!a.regionMatches(j+1,b,j+1,n-j-1) || FlickKeys.code(a.charAt(j))==0)return 50;
        return FlickKeys.costOf(a.charAt(j),b.charAt(j));
    }

    // Called only after protected-input checks. Secondary options are joined
    // only to *unchanged*, identifiable roots; never rewrite text to the left.
    static Match suggest(QwertyCorrection m,String word,boolean grid){
        return suggest(m,word,grid,null);
    }
    private static boolean alphabet(String s){
        if(s==null)return false;
        for(int i=0;i<s.length();i++)if(s.charAt(i)<'a'||s.charAt(i)>'z')return false;
        return true;
    }
    // A typed "nn" before a consonant and the single "n" stored by the
    // reading converter are the same mora. Count neither as a second error.
    // Keep the reconstructed keystrokes too (e.g. small kana via L or X).
    private static int keyCost(String keys,String target,int[][] work){
        if(keys==null || Math.abs(target.length()-keys.length())>1 || target.startsWith(keys))return 50;
        return JapanesePrediction.distance(keys,target,10,work,QwertyCorrection.NEIGHBORS);
    }
    static Match suggest(QwertyCorrection m,String word,boolean grid,String actual){
        if(word==null || word.length()<5 || word.length()>24 || KeyErrors.hasNumber(word) ||
                m.knownReading(word) || m.regional.exact(word) || exact(m,word) ||
                m.protectedForm(word) || m.compoundReading(word) || m.shortCompound(word))return null;
        KeyErrors.Picks picks=null;
        int[][] work=null;
        for(int i=Math.min(16,word.length()-2);i>=Math.max(3,word.length()-7);i--){
            if(!root(m,word,i))continue;
            String stem=word.substring(0,i),tail=word.substring(i);
            String keys=null,canonical=null;
            if(!grid){
                String plain=RegionalJapanese.expanded(tail);
                if(plain==null)continue;
                keys=RomajiDetector.lettersForReading(plain,false);
                if(alphabet(keys) && keys.length()>=3 && keys.length()<=22)canonical=keys;
                if(actual!=null)for(int alt=0;alt<2;alt++){
                    String left=RegionalJapanese.spelling(stem,alt!=0);
                    if(left!=null && actual.startsWith(left)){
                        keys=actual.substring(left.length());break;
                    }
                }
                if(!alphabet(keys) || keys.length()<3 || keys.length()>22)continue;
                if(keys.equals(canonical))canonical=null;
                if(work==null)work=new int[3][33];
            }
            for(Form f:ALL){
                if(!f.accepts(word.charAt(i-1)))continue;
                int cost;
                if(grid)cost=keypad(tail,f.text);
                else{
                    if(!alphabet(f.keys))continue;
                    cost=keyCost(keys,f.keys,work);
                    if(canonical!=null && cost>10)cost=keyCost(canonical,f.keys,work);
                }
                // A longer ending can support one non-neighbour miss if the
                // other kana are identical and the direction was preserved.
                boolean sameDirection=grid && cost<=16 && tail.length()>=3 && tail.length()==f.text.length()
                        && tail.regionMatches(0,f.text,0,tail.length()-1)
                        && FlickKeys.dir(tail.charAt(tail.length()-1))==FlickKeys.dir(f.text.charAt(f.text.length()-1));
                if(cost<=0 || cost>10 && !sameDirection ||
                        tail.length()==2 && tail.charAt(0)!=f.text.charAt(0))continue;
                if(picks==null)picks=new KeyErrors.Picks();
                picks.add(stem+f.text,cost+Math.min(3,word.length()-i-2));
            }
        }
        return picks==null?null:picks.offer();
    }
    static Match append(Match m,String candidate){
        if(candidate==null || m!=null && (m.confident || m.extra!=null ||
                candidate.equals(m.value) || candidate.equals(m.alternative) || candidate.equals(m.reserve)))return m;
        if(m==null)return new Match(candidate,false);
        if(m.alternative==null)return new Match(m.value,candidate,false);
        if(m.reserve==null)return new Match(m.value,m.alternative,candidate,false);
        return new Match(m.value,m.alternative,m.reserve,candidate,false);
    }
    private DialectTail(){}
}
