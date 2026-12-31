// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import java.util.*;
import dev.mozkey.bridge.QwertyCorrection.Language;
import dev.mozkey.bridge.PersonalLexicon.Row;

/** Shared word readings, independent choices per keypad. Old releases ignore the
 * reserved '~' keyspace in the gesture records. Storage format and quota stay unchanged. */
final class FlickHistory {
    private final Map<String,Row> words=new HashMap<>();
    private final Map<String,Row> choices=new HashMap<>();
    private final Map<String,Integer> pairs=new HashMap<>();

    static String trigger(String text,Language lang){
        String s=FlickKeys.normalize(text,lang==Language.JAPANESE);
        return s==null ? null : "~"+s;
    }
    static Row choice(Language lang,String raw,String chosen){
        String key=trigger(raw,lang);
        if(key==null || !chosen.isEmpty() && PersonalLexicon.word(lang,chosen,chosen)==null)return null;
        return new Row(null,PersonalLexicon.SWIPE,lang,key,chosen,1);
    }
    static boolean flick(Row row){return row.kind==PersonalLexicon.SWIPE && row.key.startsWith("~");}
    synchronized void publish(Row row) {
        if(flick(row)){
            learn(choices.put(row.key,row),-1);
            learn(row,1);
        } else if(row.kind==PersonalLexicon.WORD){
            Row prior=words.get(row.key);
            if(prior==null || row.count>=prior.count)words.put(row.key,row);
        }
    }
    // A change has to recur in distinct words. Do not extrapolate a repeated
    // single choice, a number, or an ambiguous many-to-many edit.
    private void learn(Row row,int delta) {
        if(row==null || row.value.isEmpty())return;
        String a=row.key.substring(1), b=FlickKeys.normalize(row.value,row.language==Language.JAPANESE);
        if(b==null || Math.abs(a.length()-b.length())>1 || KeyErrors.hasNumber(a))return;
        int start=0;
        while(start<Math.min(a.length(),b.length()) && a.charAt(start)==b.charAt(start))start++;
        int p=a.length(),q=b.length();
        while(p>start && q>start && a.charAt(p-1)==b.charAt(q-1)){p--;q--;}
        String x=a.substring(start,p),y=b.substring(start,q);
        if((x.length()<=1 && y.length()<=1) || (x.length()==2 && y.length()==2 &&
                x.charAt(0)==y.charAt(1) && x.charAt(1)==y.charAt(0))){
            String tag=x+"|"+y;
            int n=pairs.getOrDefault(tag,0)+delta;
            if(n<=0)pairs.remove(tag);else pairs.put(tag,n);
        }
    }
    synchronized Row decision(String normalized){return choices.get("~"+normalized);}
    synchronized boolean exact(String normalized){return words.containsKey(normalized);}
    synchronized String[] traceWords(Language language){
        ArrayList<String> learned=new ArrayList<>();
        for(Row r:words.values())if(r.language==language && r.count>=3 && r.key.length()>=3 &&
                r.key.length()<=24 && !KeyErrors.hasNumber(r.key))learned.add(r.key);
        return learned.toArray(new String[0]);
    }
    static final class Snapshot {
        final Map<String,Integer> habits;
        final Row[] words;
        Snapshot(Map<String,Integer> h,Row[] w){habits=h;words=w;}
    }
    synchronized Snapshot snapshot(Language lang,int n){
        if(words.isEmpty() && pairs.isEmpty())return null;
        List<Row> group=new ArrayList<>();
        for(Row r:words.values())if(r.language==lang && Math.abs(r.key.length()-n)<=2 &&
                r.key.length()>=3 && r.key.length()<=24)group.add(r);
        Map<String,Integer> h=new HashMap<>();
        for(Map.Entry<String,Integer> p:pairs.entrySet()) if(p.getValue()>=2) h.put(p.getKey(),p.getValue());
        return new Snapshot(h,group.toArray(new Row[0]));
    }
}
