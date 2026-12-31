// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import static dev.mozkey.bridge.Settings.*;

import android.content.Context;
import android.content.SharedPreferences;

/** Presentation of the layout-specific settings. No migration or writes on open. */
final class InputOptions {
    private InputOptions() {}

    enum Page {
        MAIN("日本語入力"), CORRECTION("打ち間違い補正"), GESTURES("グライド入力と削除"),
        ROMAN("QWERTYの詳細"), FLICK("12キーの詳細");

        final String title;
        Page(String title) { this.title = title; }

        static Page from(String name) {
            for (Page p : values()) if (p.name().equals(name)) return p;
            return MAIN;
        }
    }

    private static final String DELETE_HELP = "削除キーを左にスワイプすると、日本語は1文節、英語は1単語ずつすぐに消えます。"
            + "指を離さず右に戻すと、戻した分だけ復元します。指を離すと確定します。1回分の距離を選んでください。";

    private static Item swipe(String key, String layout) {
        return new Item(key, layout + "のスワイプ距離", DELETE_HELP, Kind.CHOICE, "normal",
                new String[]{"off", "short", "normal", "wide"},
                new String[]{"オフ", "短め", "標準", "長め"});
    }

    private static final Item SWIPE = swipe(SWIPE_STEP, "QWERTY");
    private static final Item FLICK_SWIPE = swipe(FLICK_STEP, "12キー");
    private static final Item DIALECT = new Item(QWERTY_DIALECT, "方言の候補",
            "全国の方言を候補に含める配列を選びます。地域による優先順位はありません。",
            Kind.CHOICE, "both", new String[]{"both", "qwerty", "flick", "off"},
            new String[]{"両方の配列", "QWERTYだけ", "12キーだけ", "オフ"});
    private static final Item SIZE = new Item(QWERTY_DEEP, "補正の処理量",
            "「超軽量」は負荷を抑え、グライド入力の追加候補も止めます。「標準」は処理量と精度のバランスを取り、"
            + "「フル」は必要なときに大型モデルも使います。「端末に合わせる」ではメモリに応じて大型モデルを追加します。",
            Kind.CHOICE, "auto", new String[]{"auto", "lite", "off", "on"},
            new String[]{"端末に合わせる", "超軽量", "標準", "フル"});

    static Item item(String key) {
        if (SWIPE_STEP.equals(key)) return SWIPE;
        if (FLICK_STEP.equals(key)) return FLICK_SWIPE;
        if (QWERTY_DIALECT.equals(key)) return DIALECT;
        if (QWERTY_DEEP.equals(key)) return SIZE;
        for (Section s : SECTIONS) if (s.input)
            for (Item i : s.items) if (key.equals(i.key)) return i;
        throw new IllegalArgumentException(key);
    }

    static String value(SharedPreferences prefs, Item item) {
        if (item == SWIPE || item == FLICK_SWIPE) {
            if (!on(prefs, item == SWIPE ? SWIPE_DELETE : FLICK_DELETE)) return "off";
        } else if (item == SIZE) {
            if (on(prefs, QWERTY_LITE)) return "lite";
        } else if (item == DIALECT) {
            boolean roman = !RegionalJapanese.OFF.equals(prefs.getAll().get(QWERTY_DIALECT));
            boolean flick = !RegionalJapanese.OFF.equals(prefs.getAll().get(FLICK_DIALECT));
            return roman ? (flick ? "both" : "qwerty") : (flick ? "flick" : "off");
        }
        return get(prefs, item);
    }

    /** One edit per user choice. Turning deletion off retains the previous distance. */
    static void select(SharedPreferences prefs, Item item, String value) {
        SharedPreferences.Editor edit = prefs.edit();
        if (item == SWIPE || item == FLICK_SWIPE) {
            boolean enabled = !"off".equals(value);
            edit.putBoolean(item == SWIPE ? SWIPE_DELETE : FLICK_DELETE, enabled);
            if (enabled) edit.putString(item.key, value);
        } else if (item == SIZE) {
            boolean lite = "lite".equals(value);
            edit.putBoolean(QWERTY_LITE, lite);
            if (!lite) edit.putString(QWERTY_DEEP, value);
        } else if (item == DIALECT) {
            edit.putString(QWERTY_DIALECT, "both".equals(value) || "qwerty".equals(value)
                    ? RegionalJapanese.ALL : RegionalJapanese.OFF);
            edit.putString(FLICK_DIALECT, "both".equals(value) || "flick".equals(value)
                    ? RegionalJapanese.ALL : RegionalJapanese.OFF);
        } else edit.putString(item.key, value);
        edit.apply();
    }

    static boolean hidden(Context c, String key) {
        if (FLICK_TRACE_PERSONAL.equals(key)) return !bool(c, FLICK_TRACE, false);
        return (QWERTY_GLIDE_REVIEW.equals(key) || QWERTY_PERSONAL_GLIDE.equals(key))
                && "off".equals(string(c, GLIDE_MODE, "follow"));
    }

    static String describe(Context c, Item item, String value, String label) {
        if (item == SWIPE || item == FLICK_SWIPE)
            return "off".equals(value) ? label : label + "・右に戻すと復元";
        if (item == SIZE && (!bool(c, QWERTY_NET, true) || !bool(c, QWERTY_STRONG, true)
                || "off".equals(string(c, QWERTY_JA, "suggest"))))
            return label + "（文字の推定はオフ）";
        if (QWERTY_LEARN.equals(item.key) && !"off".equals(value)) {
            if (!QwertyLearning.usesHistory(c, false)) return label + "（履歴の設定で停止中）";
            if (!QwertyLearning.canFit(c) && "learn".equals(value))
                return label + "（現在は学習済みの語だけ使用）";
        }
        return label;
    }

    static String unavailable(Context c, String key) {
        if (QWERTY_KEEP_READING.equals(key) && LiveTyping.millis(c) == 0)
            return "待ち時間を設定すると使えます";
        if (FLICK_SIZE.equals(key) && !bool(c, FLICK_STRONG, true))
            return "「補正を強化」がオフの間は超軽量です";
        if (FLICK_LEARN.equals(key) && !QwertyLearning.usesHistory(c, false))
            return "共通の学習がオフです";
        if (FLICK_TRACE_PERSONAL.equals(key) && !QwertyLearning.usesHistory(c, true))
            return "12キーの学習がオフです";
        boolean slide = QWERTY_GLIDE_REVIEW.equals(key) || QWERTY_PERSONAL_GLIDE.equals(key);
        if (slide || QWERTY_FIT.equals(key) || QWERTY_NET.equals(key)) {
            if ("off".equals(string(c, QWERTY_JA, "suggest"))) return "QWERTYの日本語の補正がオフです";
            if (!bool(c, QWERTY_STRONG, true)) return "「日本語の補正を強化」がオフです";
        }
        if (slide && bool(c, QWERTY_LITE, false)) return "補正の処理量が「超軽量」のため使えません";
        if (QWERTY_FIT.equals(key) && !bool(c, QWERTY_TOUCH, true)) return "「隣の文字も候補に出す」がオフです";
        if ((QWERTY_FIT.equals(key) || QWERTY_PERSONAL_GLIDE.equals(key)) && !QwertyLearning.usesHistory(c, false))
            return "補正の学習がオフです";
        return null;
    }
}
