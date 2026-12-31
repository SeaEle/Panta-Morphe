// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.QwertyCorrection.Language;
import dev.mozkey.bridge.QwertyCorrection.Match;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.security.MessageDigest;

/** Final evaluation. Read the same immutable synthetic test schedule on all hosts.
 * Results are aggregate counters only. No individual cases are printed. */
public final class BlindEval {
    static final String SHA="89a16b18762db0388e5f5dcf88721cd358506dd33babba3e30dca1b1415706ce";
    static final class Count {
        int n,exact,need,hit,first,autoCorrect,autoWrong,wrongOnly,extraOnExact,changedExact;
        public String toString() {
            return n+","+exact+","+need+","+hit+","+first+","+autoCorrect+","+autoWrong+","+
                    wrongOnly+","+extraOnExact+","+changedExact;
        }
    }
    public static void main(String[] args) throws Exception {
        Path file=Paths.get(args[1]);
        byte[] sha=MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
        StringBuilder id=new StringBuilder();
        for(byte b:sha) id.append(String.format(Locale.ROOT,"%02x",b&255));
        if (!SHA.contentEquals(id)) throw new AssertionError("Unexpected benchmark");
        boolean lite=args[2].equals("lite"), disabled=args[2].equals("no-net");
        RomanNet net=args.length>3 ? new RomanNet(Files.readAllBytes(Paths.get(args[3]))) :
                lite ? RomanLiteWeights.NETWORK : RomanWeights.NETWORK;
        RomanNet extra=args.length>4 ? new RomanNet(Files.readAllBytes(Paths.get(args[4]))) : null;
        QwertyCorrection model=new QwertyCorrection(DictionaryLoader.fromZipFile(new File(args[0])),
                net,extra,false);
        Map<String,Count> results=new LinkedHashMap<>();
        for (String row:Files.readAllLines(file)) {
            String[] f=row.split("\t");
            String label=f[0],target=f[1],taps=f[3];
            String draft=label.equals("clean") || label.equals("compound")?target:AdaptiveBenchmark.draft(taps);
            TouchEvidence hints=null;
            if (!label.equals("clean") && !label.equals("compound")) {
                hints=new TouchEvidence();
                for(int i=0;i<taps.length();i++) hints.tap(taps.charAt(i),(char)0);
            }
            Match m=model.suggest(Language.JAPANESE,draft,true,!disabled,null,lite,RegionalJapanese.ALL,hints);
            Count c=results.computeIfAbsent(label,k->new Count());
            c.n++;
            if (draft.equals(target) || label.equals("prefix")) {
                c.exact++;
                if (m!=null) c.extraOnExact++;
                if (m!=null && m.confident && !m.value.equals(draft)) c.changedExact++;
            } else {
                c.need++;
                if (m!=null) {
                    if (m.value.equals(target)) {
                        c.first++;
                        c.hit++;
                        if (m.confident) c.autoCorrect++;
                    } else {
                        if (target.equals(m.alternative)) c.hit++;
                        else c.wrongOnly++;
                        if (m.confident) c.autoWrong++;
                    }
                }
            }
        }
        if (results.size()!=13) throw new AssertionError();
        System.out.println("profile,n,exact,need,hit,first,autoCorrect,autoWrong,wrongOnly,extraOnExact,changedExact");
        for (String label:results.keySet()) {
            Count c=results.get(label);
            if (c.n!=1800 || c.exact+c.need!=c.n || c.first>c.hit || c.hit>c.need) throw new AssertionError();
            System.out.println(label+","+c);
        }
    }
}
