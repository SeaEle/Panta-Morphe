// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.*;
import java.nio.file.*;
import java.util.*;
import static dev.mozkey.bridge.QwertyCorrection.*;

/** Synthetic edits replayed at 4 locations. Do not infer a person's error
 * distribution from the selected edges. No live input or device state. */
public final class MixedTapBenchmark {
    static final String[] ROWS={"1234567890","qwertyuiop","asdfghjkl","zxcvbnm"};
    static final String[] KINDS={"clean","diagonal","two","transpose-edge","extra-edge",
        "gap-two","three","digit-edge","missing-edge","gap-transpose-edge","repeat-edge"};
    static final float[] X=new float[128],Y=new float[128];
    static {
        for(int y=0;y<4;y++) for(int x=0;x<ROWS[y].length();x++) {
            char c=ROWS[y].charAt(x);
            X[c]=(x+(10-ROWS[y].length())*.5f)*39/38;
            Y[c]=y*47f/46;
        }
    }
    static char adjacent(char c,Random r,boolean diagonal) {
        int count=0;
        char best=0;
        for(char key='a';key<='z';key++) {
            if(c==key || diagonal && Y[key]==Y[c]) continue;
            float dx=X[c]-X[key],dy=Y[c]-Y[key];
            if (dx*dx+dy*dy<1.51f && r.nextInt(++count)==0) best=key;
        }
        if (best==0) throw new AssertionError("No neighbor for "+c);
        return best;
    }
    static char edge(char c,char intended,float amount) {
        float x=amount*(X[intended]-X[c]),y=amount*(Y[intended]-Y[c]);
        float distance=Float.POSITIVE_INFINITY;
        char winner=0;
        for(char key='a';key<='z';key++) {
            if(key==c || KeyErrors.digit(c) && KeyErrors.verticalCost(c,key)>10) continue;
            float d=TouchEvidence.proximity(x,y,X[key]-X[c],Y[key]-Y[c]);
            if (d<distance) {distance=d;winner=key;}
        }
        return winner;
    }
    static TouchEvidence taps(String bad,String intended,int mode,Random r) {
        TouchEvidence t=new TouchEvidence();
        for(int i=0;i<bad.length();i++) {
            char k=bad.charAt(i),w=intended.charAt(i);
            boolean wrong=w!=k;
            boolean use=mode==1 && wrong || mode==2 && r.nextDouble()<(wrong?.65:.075) || mode==3;
            char target=wrong && mode!=3 ? w : adjacent(k,r,false);
            if (mode==3 && w==target) use=false;
            float amount=use ? .40f+.07f*r.nextFloat() : .14f*r.nextFloat();
            char hint=edge(k,target,amount);
            if (mode==0 && hint!=0 || mode==1 && wrong && hint!=w) throw new AssertionError(k+" "+w+" "+hint);
            t.tap(k,hint);
        }
        return t;
    }
    static String[] alter(String keys,int kind,Random r) {
        StringBuilder b=new StringBuilder(keys);
        if (kind==5 || kind==8 || kind==9) b.deleteCharAt(r.nextInt(b.length()-1));
        int at=-1;
        if (kind==3 || kind==9) {
            int n=0;
            for(int i=0;i+1<b.length();i++) if (b.charAt(i)!=b.charAt(i+1) && r.nextInt(++n)==0) at=i;
            if (at<0) return null;
            char tmp=b.charAt(at);
            b.setCharAt(at,b.charAt(at+1));
            b.setCharAt(at+1,tmp);
        } else if (kind==4 || kind==10) {
            at=r.nextInt(b.length());
            b.insert(at,kind==10?b.charAt(at):adjacent(b.charAt(at),r,false));
        }
        String intended=b.toString();
        List<Integer> positions=new ArrayList<>();
        for(int i=0;i<b.length();i++) if(i!=at && (at<0 || i!=at+1)) positions.add(i);
        Collections.shuffle(positions,r);
        if (kind==7) {
            int i=0;
            while(i<positions.size() && ROWS[1].indexOf(b.charAt(positions.get(i)))<0) i++;
            if (i==positions.size()) return null;
            int j=positions.remove(i);
            b.setCharAt(j,ROWS[0].charAt(ROWS[1].indexOf(b.charAt(j))));
        }
        int count=kind==0 ? 0 : kind==6 ? 3 : kind==2 || kind==5 ? 2 : 1;
        for(int i=0;i<count;i++) {
            int j=positions.get(i);
            b.setCharAt(j,adjacent(b.charAt(j),r,kind==1));
        }
        return new String[]{b.toString(),intended};
    }
    static int[] run(QwertyCorrection model,List<String> rows,int k,int n,long seed) {
        int[] stats=new int[1+8*4];
        Random r=new Random(seed+131*k);
        boolean sample=Boolean.getBoolean("examples");
        boolean audit=Boolean.getBoolean("audit");
        for(String line:rows) {
            String[] f=line.split("\t");
            String target=f[0],keys=f[1].split(" ")[0];
            if (keys.length()<7 || keys.length()>16 || !keys.matches("[a-z]+") || target.length()<4 ||
                    !AdaptiveBenchmark.draft(keys).equals(target)) continue;
            int turn=r.nextInt();
            String[] pair=alter(keys,k,new Random(turn));
            if (pair==null) continue;
            String bad=pair[0],shown=AdaptiveBenchmark.draft(bad);
            if (k!=0 && shown.equals(target)) continue;
            boolean center=false;
            for (int mode=0;mode<4;mode++) {
                TouchEvidence t=taps(bad,pair[1],mode,new Random(77259L+turn+mode));
                Match hit=model.suggest(Language.JAPANESE,shown,true,true,null,false,"all",t);
                boolean found=NeuralBenchmark.has(hit,target);
                if (mode==0) center=found;
                int p=1+mode*8;
                if (hit!=null && hit.value.equals(target)) stats[p]++;
                if (found) stats[p+1]++;
                else if (hit!=null) stats[p+2]++;
                if (hit!=null && hit.confident && !hit.value.equals(target)) stats[p+3]++;
                if (hit!=null && hit.confident && hit.value.equals(target)) stats[p+4]++;
                if (center && !found) stats[p+5]++;
                if (!center && found) stats[p+6]++;
                if (t.count>0) stats[p+7]++;
                if (audit && (mode==3 || mode==1) && !center && (hit!=null || mode==1)) {
                    String a=RomajiDetector.lettersForReading(shown,false);
                    String b=RomajiDetector.lettersForReading(shown,true);
                    StringBuilder changes=new StringBuilder();
                    for(int j=0;j<t.count;j++) changes.append(t.change(bad,1<<j)).append('/');
                    System.err.println("audit "+mode+" "+KINDS[k]+" "+stats[0]+" "+keys+" "+target+
                            " "+bad+" "+pair[1]+" "+shown+" "+TouchBenchmark.describe(hit)+" "+a+" "+b+" "+changes+
                            " "+(t.matches(a)||t.matches(b))+" "+model.extraAllowed(shown,null,"all")+" "+model.compoundReading(shown));
                }
                if (sample && mode==1 && stats[0]<65)
                    System.err.println(KINDS[k]+" "+keys+" "+target+" "+bad+" "+pair[1]+" "+shown+" "+center+" "+TouchBenchmark.describe(hit));
            }
            if (++stats[0]==n) break;
        }
        if (stats[0]!=n) throw new AssertionError("sample count "+stats[0]);
        return stats;
    }
    public static void main(String[] args) throws Exception {
        QwertyCorrection model=new QwertyCorrection(DictionaryLoader.fromZipFile(Paths.get(args[0]).toFile()),
                RomanWeights.NETWORK,RomanLargeWeights.NETWORK,false);
        List<String> all=new ArrayList<>(Files.readAllLines(Paths.get(args[1])));
        long seed=Long.getLong("seed",181405L);
        Collections.shuffle(all,new Random(seed));
        System.out.print("profile,n");
        for(String mode:new String[]{"center","edge","mixed","noise"})
            for (String field:new String[]{"First","Hit","Wrong","AutoWrong","AutoRight","Lost","Gained","Hint"})
                System.out.print(","+mode+field);
        System.out.println();
        for(int i=0;i<KINDS.length;i++) {
            if (!Arrays.asList(System.getProperty("cases",String.join(",",KINDS)).split(",")).contains(KINDS[i])) continue;
            int[] stats=run(model,all,i,Integer.getInteger("samples",240),seed);
            System.out.print(KINDS[i]);
            for (int count:stats) System.out.print(","+count);
            System.out.println();
        }
    }
}
