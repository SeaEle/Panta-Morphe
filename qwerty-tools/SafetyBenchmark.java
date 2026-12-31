// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.QwertyCorrection.Language;
import java.io.File;
import java.util.*;

/** Correct synthetic, productive constructions which are often not dictionary entries. */
public final class SafetyBenchmark {
    static QwertyCorrection model;
    static void test(String label,Collection<String> words) {
        int n=0,known=0,base=0,ml=0,auto=0;
        for (String s:words) {
            n++;
            if (model.knownReading(s)) known++;
            QwertyCorrection.Match b=model.suggest(Language.JAPANESE,s,true,false,null);
            QwertyCorrection.Match m=model.suggest(Language.JAPANESE,s);
            if (b!=null) base++;
            if (m==null) continue;
            ml++;
            if (m.confident) auto++;
            if (System.getProperty("inspect")!=null && (ml<=10 || m.confident))
                System.err.println(label+" "+s+" "+m.value+" "+m.confident+" "+(b!=null));
        }
        System.out.println(label+","+n+","+known+","+base+","+ml+","+auto);
    }

    static List<String> join(String left,String right) {
        List<String> all=new ArrayList<>();
        for (String a:left.split(" ")) for (String b:right.split(" ")) all.add(a+b);
        return all;
    }
    public static void main(String[] args) throws Exception {
        model=new QwertyCorrection(DictionaryLoader.fromZipFile(new File(args[0])),RomanWeights.NETWORK,
                Boolean.getBoolean("staged") ? RomanLargeWeights.NETWORK : null,false);
        String nouns="あした きょう あさって こんばん おひる わたし ぼく あなた みんな ともだち せんせい かぞく しごと おかね でんしゃ かいぎ びょういん かいもの がっこう きっさてん とうきょう おおさか あおぞら かさ やくそく はなし でんわ じかん らいしゅう たのしみ でんき しんかんせん くるま かいしゃ ぱそこん あさごはん らーめん げつようび あしたのあさ おこのみやき あそび りょこう きのう じてんしゃ";
        System.out.println("case,n,known,withoutML,withML,wrongAuto");
        test("particles",join(nouns,"は が に で も の を へ と から まで なら だけ こそ だよ だね です ですか だから じゃない ですけど にしよう だった だったよ でした ですね だろう"));
        test("inflections",join("たべ み ね きき かい かき あそび かわり かえり つくり し はなし まち おくり えらび いき のみ しらべ わかり たすかり なり はいり はじめ つづけ すみ つかい もらい おもい しり だし","ます ました ません ましょう たい たくない たいです たいんだけど ましょうか ますね ますか ましたか ませんか たかった ながら そう そうです"));
        test("compounds",join("あおぞら はるかぜ ほしぞら たんぽぽ ちいさな とびいろ みずたま あさひ はなび かざぐるま きらきら にじいろ きいろい あかい まあるい まっしろな しろい ゆきぐに まちなか おおきな ちいさい","まつり こうえん でんしゃ しょくどう ひろば さんぽ ねこ らじお ひこうき ばす うた としょかん ほいくえん しょうてん きっさてん どうぶつえん ものがたり たより"));
        test("numbers",join("1 2 3 4 5 6 7 8 9 0 10 12 123 2026 ５ ５００","えん にち じかん ふん かい ねん がつ にん こ せんち きろ つめ まい わり くらい びょう れつ さつ じはん"));
        test("suffixNumbers",join(nouns,"1 2 3 5 9 10 20 2026 ５ １こ 2こ 3にん 3じ 5えん 7ふん 2かい 1つ 2つ 3つ 4つ"));
        test("identifiers",Arrays.asList(("GitHub Pixel10Pro Panta-Morphe SHA256 Kotlin2 MacBookPro Microsoft365 JSON OAuth2.0 2FA HTML5 Windows11 Corei7 A4 3D UTF8 v1.0 build2026 Android17 Gboard SwiftKey abc123 user5@example.org example.com https://example.org/a9 Pixel9Pro iPhone16Pro WiFi6 Bluetooth5.3 dev.mozkey.test IPv6 12:35 2026/12/28 123-4567 03-0000-0000 １２００円 7月8日 3人分 3じ30ぷん 2000えん 3いんち 0じ りんご5こ 第5回").split(" ")));
    }
}
