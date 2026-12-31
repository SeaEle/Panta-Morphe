package dev.mozkey.bridge;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Mozkey's settings: what the settings screen shows and how each one reaches its target.
 *
 * An engine setting is keyed by its Mozc config field name (dots reach into sub-messages); the
 * native bridge sets it on the engine's config by reflection. Only settings the user changed are
 * sent, so the rest keep the engine's defaults. Keys starting with "strip." are the strip's own.
 */
final class Settings {
    static final String PREFS = "mozkey_settings";
    static final String STRIP_HIDE_CANDIDATES = "strip.hide_candidates_until_focus";
    static final String STRIP_AUTO_SHOW_USER_DICT = "strip.auto_show_user_dict";
    /** Gboard's own candidates in its bar too (StockEngine); read by the engine. */
    static final String GBOARD_CANDIDATES = "bridge.gboard_candidates";
    static final String STRIP_MAX_LINES = "strip.max_lines";
    /** The rest of a word not typed yet, shown faintly at the strip's end (SegmentStrip). */
    static final String STRIP_COMPLETION = "strip.completion";
    /** Words put together by hand (WordOffer): offered on a button, or not looked for. */
    static final String WORD_REGISTER = "strip.word_register";
    static final String WORD_ASK = "ask";
    static final String WORD_OFF = "off";
    /** Lines the strip may grow to while a boundary is dragged (lifted over the app). */
    static final String STRIP_DRAG_LINES = "strip.drag_max_lines";
    /** Not a Mozc config field: the bridge reads it (mozcjni.cc, BracketCursorOn). */
    static final String BRACKET_CURSOR = "bridge.bracket_cursor";
    static final String HALFWIDTH_ALNUM = "bridge.halfwidth_alnum";
    static final String COMMIT_CONVERTED = "bridge.commit_converted";
    /** A segment deleted in stays in kana until something is typed (mozcjni.cc, HoldOnDeleteOn). */
    static final String HOLD_ON_DELETE = "bridge.hold_on_delete";
    /** mozcjni.cc TapFixOn reads it. */
    static final String TAP_FIX = "bridge.tap_fix";
    /** How readily it does; mozcjni.cc TapStrength reads it. */
    static final String TAP_STRENGTH = "bridge.tap_strength";
    static final String STRENGTH_WEAK = "weak", STRENGTH_NORMAL = "normal", STRENGTH_STRONG = "strong";
    /** The typo correction by where the fingers were as well; mozcjni.cc TypoTapsOn reads it. */
    static final String TYPO_TAPS = "bridge.typo_taps";
    /** Typos corrected while the sentence is typed, after each beat; mozcjni.cc TypoBeatsOn reads it. */
    static final String TYPO_BEATS = "bridge.typo_beats";
    /** Zenz judges those corrections as well, and they are made at once; mozcjni.cc TypoZenzOn reads it. */
    static final String TYPO_ZENZ = "bridge.typo_zenz";
    /** How readily the three above, and Gboard's own correction, put something right (not TAP_FIX). */
    static final String TYPO_STRENGTH = "bridge.typo_strength";
    /** With more segments than this open, the first ones are fixed by themselves (0: never). */
    static final String AUTO_COMMIT = "bridge.auto_commit";
    /** The kana just put right are green in the strip for a moment. */
    static final String TYPO_MARK = "strip.typo_mark";
    /** When the user's own slips were last forgotten (mozcjni.cc, TypoHabitCleared). */
    static final String TYPO_HABIT_CLEARED = "bridge.typo_habit_cleared";
    /** Live conversion, or Gboard's own conversion (InputMode). */
    static final String INPUT_MODE = "strip.input_mode";
    static final String MODE_LIVE = "live", MODE_SIMPLE = "simple";
    /** Not a Mozc config field: Space in an open sentence (mozcjni.cc, SpaceCommitsOn). */
    static final String SPACE = "bridge.space";
    static final String SPACE_SEGMENT = "bridge.space_segment";
    /** On-screen Enter in an open sentence: newline, commit only, or commit + down-swipe newline. */
    static final String ENTER = "strip.enter";
    static final String ENTER_NEWLINE = "newline";
    static final String ENTER_COMMIT = "commit";
    static final String ENTER_SWIPE = "swipe";
    /** Meltype automatic Japanese/English detection on QWERTY romaji & hardware keyboard. */
    static final String MELTYPE_AUTO_DETECT = "bridge.meltype_auto_detect";
    // bridge.three_layer (editing in the middle of the sentence) is always on since v1.4.3:
    // no setting any more (libmozkey's ThreeLayerOn() ignores a stored value).
    static final String MELTYPE_AUTO_CANONICAL = "bridge.meltype_auto_canonical";
    static final String MELTYPE_USE_LEARNING = "bridge.meltype_use_learning";
    /** Experimental: Zenz also re-evaluates the three-layer prefix/active when typing on. */
    static final String THREE_ZENZ_PREFIX = "bridge.three_zenz_prefix";
    /** Glide typing: Sumire's best readings picked again with Mozc's conversion cost (Glide). */
    static final String GLIDE_RERANK = "strip.glide_rerank";
    /** Glide typing, experimental: a glide right after another reads the two together (Glide). */
    static final String GLIDE_JOINT = "strip.glide_joint";
    /** Test builds: glide the readings the strip shows, to measure accuracy (GlideLog). */
    static final String GLIDE_EVAL = "strip.glide_eval";
    static final String GLIDE_EVAL_INDEX = "strip.glide_eval_index";
    static final String GLIDE_RESCORE = "strip.glide_rescore";
    static final String GLIDE_EVAL_PAIRS = "strip.glide_eval_pairs";
    static final String GLIDE_EVAL_PAIR_INDEX = "strip.glide_eval_pair_index";
    static final String SPACE_CANDIDATE = "candidate";
    static final String SPACE_HALF = "half";
    static final String SPACE_MODE = "mode";
    static final String SPACE_MATCH = "match";
    static final String SPACE_FULL = "full";

    enum Kind { BOOL, CHOICE, FLAGS }

    static final class Item {
        final String key, title, summary;
        final Kind kind;
        final String def;          // default, as stored text
        final String[] values;     // CHOICE: stored values; FLAGS: bit values
        final String[] labels;
        String dependsOn;          // shown disabled while this BOOL setting is off

        Item(String key, String title, String summary, Kind kind, String def, String[] values, String[] labels) {
            this.key = key;
            this.title = title;
            this.summary = summary;
            this.kind = kind;
            this.def = def;
            this.values = values;
            this.labels = labels;
        }
    }

    static final class Section {
        final String title;
        final List<Item> items = new ArrayList<>();
        boolean debugOnly;  // shown in the test build only (debugBuild)

        Section(String title) {
            this.title = title;
        }
    }

    static final List<Section> SECTIONS = new ArrayList<>();

    private static Section section(String title) {
        Section s = new Section(title);
        SECTIONS.add(s);
        return s;
    }

    private static Item bool(Section s, String key, String title, String summary, boolean def) {
        Item i = new Item(key, title, summary, Kind.BOOL, Boolean.toString(def), null, null);
        s.items.add(i);
        return i;
    }

    private static Item choice(Section s, String key, String title, String def, String[] values, String[] labels) {
        return choice(s, key, title, null, def, values, labels);
    }

    private static Item choice(Section s, String key, String title, String summary, String def,
            String[] values, String[] labels) {
        Item i = new Item(key, title, summary, Kind.CHOICE, def, values, labels);
        s.items.add(i);
        return i;
    }

    private static Item flags(Section s, String key, String title, String summary, String def, String[] bits, String[] labels) {
        Item i = new Item(key, title, summary, Kind.FLAGS, def, bits, labels);
        s.items.add(i);
        return i;
    }

    private static String[] a(String... v) {
        return v;
    }

    /** Above the sections, on its own: which of them there are follows it. */
    static final Item MODE = new Item(INPUT_MODE, "入力方式", null, Kind.CHOICE, MODE_LIVE,
        a(MODE_LIVE, MODE_SIMPLE), a("ライブ変換", "シンプル（Gboardの変換）"));

    /** In the simple mode: words of mozc.data among Gboard's candidates. Read when it starts. */
    static final String COMBINED = "strip.combined_dictionary";
    static final Item COMBINED_ITEM = new Item(COMBINED, "複合辞書",
        "Gboardの候補にない語を、Mozkeyの変換辞書から足します。Gboardの候補どうしの順番は変わりません", Kind.BOOL, "true",
        null, null);

    static final String QWERTY_JA = "strip.qwerty_ja";
    static final String QWERTY_PAUSE = "strip.qwerty_pause";
    static final String QWERTY_KEEP_READING = "strip.qwerty_keep_reading";
    static final String QWERTY_EN = "strip.qwerty_en";
    static final String QWERTY_STRONG = "strip.qwerty_strong";
    static final String QWERTY_TOUCH = "strip.qwerty_touch";
    static final String QWERTY_FIT = "strip.qwerty_fitted_taps";
    static final String QWERTY_NUMBERS = "strip.qwerty_number_row";
    static final String QWERTY_GLIDE_REVIEW = "strip.qwerty_glide_review";
    static final String QWERTY_PERSONAL_GLIDE = "strip.qwerty_personal_glide";
    static final String QWERTY_LEARN = "strip.qwerty_learning";
    static final String QWERTY_DIALECT = "strip.qwerty_dialect";
    static final String QWERTY_DEEP = "strip.qwerty_second_pass";
    static final String QWERTY_LITE = "strip.qwerty_lite";
    static final String QWERTY_NET = "strip.qwerty_neural";
    static final String SWIPE_DELETE = "strip.qwerty_phrase_delete";
    static final String SWIPE_STEP = "strip.qwerty_delete_step";
    static final String FLICK_JA = "strip.flick_ja";
    static final String FLICK_EN = "strip.flick_en";
    static final String FLICK_STRONG = "strip.flick_strong";
    static final String FLICK_TOUCH = "strip.flick_touch";
    static final String FLICK_NUMBERS = "strip.flick_numbers";
    static final String FLICK_DIALECT = "strip.flick_dialect";
    static final String FLICK_NET = "strip.flick_neural";
    static final String FLICK_SIZE = "strip.flick_model_size";
    static final String FLICK_LEARN = "strip.flick_learning";
    static final String FLICK_DELETE = "strip.flick_phrase_delete";
    static final String FLICK_STEP = "strip.flick_delete_step";
    static final String FLICK_TRACE = "strip.flick_trace";
    static final String FLICK_TRACE_PERSONAL = "strip.flick_trace_personal";
    static final String GLIDE_MODE = "strip.glide_mode";
    static {
        Section correction = section("QWERTYの打ち間違い補正");
        String[] modes = a(QwertyCorrection.OFF, QwertyCorrection.SUGGEST, QwertyCorrection.AUTO);
        String[] labels = a("オフ", "候補のみ", "確定時に自動補正");
        choice(correction, QWERTY_JA, "日本語（ローマ字）", QwertyCorrection.SUGGEST, modes, labels);
        choice(correction, QWERTY_PAUSE, "最後の打鍵からライブ変換まで", "auto",
            a("auto","250","400","650","1000","0"),
            a("入力速度に合わせる（0.4〜0.65秒）","0.25秒","0.4秒","0.65秒","1秒","従来の動作"));
        bool(correction, QWERTY_KEEP_READING, "入力途中の読みを守る",
            "最後の打鍵から待つ間は、Gboardの打ち間違い補正を候補に出し、Zenzに読みの維持を求めます。従来の動作では適用しません", true);
        bool(correction, QWERTY_STRONG, "日本語の補正を強化",
            "文字抜け、余分な文字、複数の押し間違いも探します。オフで従来の補正に戻ります", true);
        bool(correction, QWERTY_NET, "前後の文字からミスを推定",
            "端末内の小型モデルで、抜けたキーや押し間違いを推定します。モデルだけで作った案は候補に表示します", true)
            .dependsOn=QWERTY_STRONG;
        bool(correction, QWERTY_LITE, "軽量モデルを使う",
            "処理の負荷を抑えます。オンのときは大型モデルとスライド用の追加索引を使いません", false)
            .dependsOn=QWERTY_NET;
        choice(correction, QWERTY_DEEP, "大型モデルで候補を追加", "auto",
              a("auto", "on", "off"),a("端末に合わせる", "オン", "オフ")).dependsOn=QWERTY_NET;
        choice(correction, QWERTY_DIALECT, "方言の入力候補", RegionalJapanese.ALL,
              a(RegionalJapanese.ALL, RegionalJapanese.OFF),a("全国共通", "オフ")).dependsOn=QWERTY_STRONG;
        choice(correction, QWERTY_EN, "英語", QwertyCorrection.SUGGEST, modes, labels);
        bool(correction, QWERTY_TOUCH, "キーの境界付近のタップを考慮",
            "隣の文字も候補に含めます。タップの位置は保存しません", true);
        bool(correction, QWERTY_FIT, "指のずれの調整を使う",
            "「使い方」で測った傾向を、日本語の補正候補に反映します。調整前は標準のままです", true)
            .dependsOn=QWERTY_TOUCH;
        bool(correction, QWERTY_NUMBERS, "数字キーの押し間違い",
            "単語に混ざった数字を近くの文字に直す候補を表示します。選んだときだけ反映します", true);

        bool(correction, QWERTY_GLIDE_REVIEW, "スライドの軌跡から候補を追加",
            "指の曲がり方や速度から、手動で選べる読みを1つ追加します。軽量モードでは使いません", true)
            .dependsOn=QWERTY_STRONG;
        bool(correction, QWERTY_PERSONAL_GLIDE, "スライド入力に学習した語を使う",
            "3回以上確定した語の読みをタップで選べる候補に追加します。指の軌跡は学習しません。軽量モードでは使いません", true)
            .dependsOn=QWERTY_STRONG;

        Section flick = section("12キーの打ち間違い補正");
        choice(flick, FLICK_JA, "12キーの日本語（かな）", QwertyCorrection.SUGGEST, modes, labels);
        choice(flick, FLICK_EN, "12キーの英語（ABC）", QwertyCorrection.SUGGEST, modes, labels);
        bool(flick, FLICK_STRONG, "12キーの補正を強化",
            "行やフリックの方向、濁点・半濁点、小さい文字、抜け・重複・入れ替わりを組み合わせて探します", true);
        bool(flick, FLICK_TOUCH, "指の位置とフリックの向きを考慮",
            "境界近くや斜めに滑ったとき、隣の文字も調べます。位置や動きは保存しません", true);
        bool(flick, FLICK_NUMBERS, "12キーの数字の押し間違い",
            "単語に混ざった数字を同じ位置や隣のキーの文字に直す候補を出します。手動で選んだときだけ反映します", true);
        bool(flick, FLICK_NET, "12キーの候補を機械学習で並べ替える",
            "端末内で文字の並びや誤り方から、どの候補が近いかを推定します", true);
        choice(flick, FLICK_SIZE, "12キーの処理量", "auto", a("auto","lite","standard","deep"),
            a("端末に合わせる","軽量","標準","詳しく調べる")).dependsOn=FLICK_STRONG;
        choice(flick, FLICK_DIALECT, "12キーの方言候補", RegionalJapanese.ALL,
            a(RegionalJapanese.ALL,RegionalJapanese.OFF),a("全国共通","オフ"));
        choice(flick, FLICK_LEARN, "12キーの個人学習", "follow",
            a("follow","read","off"),a("共通の学習設定に従う","学習済みの語だけ使う","オフ"));
        Section memory=section("補正の学習（両配列共通）");
        choice(memory, QWERTY_LEARN, "打ち間違い補正の学習", "learn",
            a("learn", "read", "off"), a("端末内で学習する", "学習済みの語だけ使う", "オフ"));
        Section strip = section("上段（文節の欄）");
        bool(strip, STRIP_HIDE_CANDIDATES, "文節を選ぶまで下の候補欄を隠す",
            "オフにすると、下の候補欄を常に表示します", true);
        bool(strip, STRIP_AUTO_SHOW_USER_DICT, "短縮よみ・単語リスト一致時に候補欄を自動表示",
            "登録した短縮よみや単語リストに一致したときだけ下の候補欄をせり上げます", true)
            .dependsOn = STRIP_HIDE_CANDIDATES;
        bool(strip, GBOARD_CANDIDATES, "Gboardの候補も出す",
            "Gboardの候補も下の候補欄に出します。メモリの使用量が約40MB増えます（「打ち間違いを自動で直す」がオンなら、ほとんど増えません）", false);
        bool(strip, STRIP_COMPLETION, "打ちかけの語の続きを表示",
            "「たんじょうび」まで打つと「プレゼント」のように、予測した語の続きを文節の欄の最後に薄く出します。タップすると入力されます", true);
        choice(strip, STRIP_MAX_LINES, "上段の最大行数", "2",
            a("1", "2", "3", "4"), a("1行", "2行まで", "3行まで", "4行まで"));
        choice(strip, STRIP_DRAG_LINES, "区切りをドラッグ中の最大行数", "3",
            a("1", "2", "3", "4", "5", "6"), a("1行", "2行まで", "3行まで", "4行まで", "5行まで", "6行まで"));
        choice(strip, AUTO_COMMIT, "文節がたまったら前から自動で確定",
            "確定していない文節がこの数を超えたら、次のキーを打ったときに、先頭の文節から順に確定します。長い文を続けて打っても重くなりません。"
                + "確定した部分は、文節の欄では選び直せません。✓やEnterでの確定は、これまでどおり使えます", "0",
            a("0", "6", "8", "10", "12"), a("オフ", "6文節", "8文節（おすすめ）", "10文節", "12文節"));

        Section word = section("単語の登録");
        choice(word, WORD_REGISTER, "変換にない語を組み立てたとき", WORD_ASK,
            a(WORD_ASK, WORD_OFF), a("登録ボタンを出す", "何もしない"));

        Section gestures = section("QWERTYのジェスチャー");
        bool(gestures, SWIPE_DELETE, "削除キーを左にスワイプして文節を削除",
            "左に引くたびに、日本語は1文節、英語は1単語ずつすぐに削除します。指を止めると削除も止まります", true);
        choice(gestures, SWIPE_STEP, "1回の削除に必要な距離", "normal",
            a("short", "normal", "wide"), a("短め", "標準", "長め")).dependsOn = SWIPE_DELETE;

        Section flickGestures = section("12キーのジェスチャー");
        bool(flickGestures, FLICK_TRACE, "12キーをなぞって単語を入力（試験版）",
            "未確定の文字がないとき、3つ以上の行キーを曲がりながらなぞります。例「あ→ら→か→た→あ」で「ありがとう」。表示された候補をタップして入力します。ABCにも対応", false);
        bool(flickGestures, FLICK_TRACE_PERSONAL, "12キーのなぞり入力に学習した語を使う",
            "3回以上確定した語も候補にします。指の軌跡は保存しません。個人学習がオフの間は使いません", true).dependsOn=FLICK_TRACE;
        bool(flickGestures, FLICK_DELETE, "12キーで削除キーを左にスワイプ",
            "引くたびに日本語は1文節、英語は1単語ずつすぐ消えます。右に戻しても復元されません", true);
        choice(flickGestures, FLICK_STEP, "12キーの削除に必要な距離", "normal",
            a("short", "normal", "wide"), a("短め", "標準", "長め")).dependsOn = FLICK_DELETE;

        Section glide = section("グライド入力");
        choice(glide, GLIDE_MODE, "日本語のスライド入力", "follow",
            a("follow", "on", "off"), a("Gboard の設定に従う", "オン", "オフ"));
        bool(glide, GLIDE_RERANK, "Mozc で候補を選び直す",
            "なぞった読みの候補から、変換しやすいものを Mozc で選びます。精度が上がる代わりに、指を離してから入力されるまで少し遅れることがあります", true);
        bool(glide, GLIDE_JOINT, "続けてなぞったとき前の部分を見直す（実験的）",
            "続けてなぞると、後ろの部分も見て直前の部分を選び直します（「っ」の抜けなど）。直すときは前の部分を消して打ち直します", false);

        Section eval = section("グライド評価（テスト版のみ）");
        eval.debugOnly = true;
        bool(eval, GLIDE_EVAL, "お題モード",
            "上段に出る読みをなぞって精度を測ります。入力欄には何も入りません", false);
        bool(eval, GLIDE_EVAL_PAIRS, "2回に分けてなぞるお題",
            "お題を前半・後半の2回でなぞります（後ろを見て前を直す仕組みの評価用）", false)
            .dependsOn = GLIDE_EVAL;
        bool(eval, GLIDE_RESCORE, "記録をMozcで再採点",
            "記録したグライドの候補にMozcの変換コストを付けて glide_costs.jsonl に書きます。終わると自動でオフに戻ります", false);

        Section meltype = section("日英自動判別（Meltype・実験的）");
        bool(meltype, MELTYPE_AUTO_DETECT, "日本語と英語を自動で判別する",
            "実験的な機能です。QWERTY ローマ字・物理キーボードで google や I want などを自動判別します（12キー・グライド入力には影響しません）", false);
        bool(meltype, MELTYPE_AUTO_CANONICAL, "固有名詞の大文字・小文字を自動補正",
            "iphone → iPhone、github → GitHub のように自動で正しい表記にします", true)
            .dependsOn = MELTYPE_AUTO_DETECT;
        bool(meltype, MELTYPE_USE_LEARNING, "日英の修正を学習する",
            "文節バーで英字・かなを切り替えた語を次回から優先します", true)
            .dependsOn = MELTYPE_AUTO_DETECT;

        Section tap = section("打ち間違い（実験的）");
        bool(tap, TAP_FIX, "隣のキーの押し間違いを直す",
            "QWERTYのローマ字入力で使います。指が触れた位置と、直前までの文字に続く自然さから、押すつもりだったキーを選んで入れます。"
                + "「ks」のようにローマ字にならないとき（ks → か）と、ローマ字になっていても押し間違いがほぼ確かなときに働きます。"
                + "英単語らしいときは直しません。直した直後に消すと、続く4文字は直しません。Gboardの設定の「自動修正」がオンのときに働きます", false);
        choice(tap, TAP_STRENGTH, "隣のキーを直す強さ",
            "強いほど、隣のキーの可能性が低くても、押し間違いという確かさが少し足りなくても直します。正しく押した文字を変えてしまうことも増えます", STRENGTH_NORMAL,
            a(STRENGTH_WEAK, STRENGTH_NORMAL, STRENGTH_STRONG), a("弱い", "普通", "強い"))
            .dependsOn = TAP_FIX;
        bool(tap, TYPO_TAPS, "指の位置も見て自動で直す",
            "「打ち間違いを自動で直す」を強化します。打つ手が止まったとき、隣のキーへの直し（けすち → けすと）、隣り合う文字の順番違い（ありがつお → ありがとう）、"
                + "ローマ字にならない所の文字の抜け・余分（hahsi → ははし）を調べ、Gboardの修正候補と比べて一番自然なものに直します。"
                + "直すほど確かでないものは、文の最後に「もしかして」と出し、タップすると直します。"
                + "Gboardの設定の「打ち間違いを自動で直す」と「自動修正」がオンのときに働きます", false);
        bool(tap, TYPO_BEATS, "打っている途中でも自動で直す",
            "1拍打つごとに、2拍以上前の打ち間違いを調べます。続けて2拍とも同じ直しが一番自然なら、手を止めなくても直します。文の最後の数文字は、「、。？！」を打ったときに直します。"
                + "「もしかして」は出ません。\n"
                + "Gboardの設定の「打ち間違いを直すまでの時間」が「即時」なら、手を止めても直しません。それ以外なら、手が止まったときにも直します。\n"
                + "よくある隣のキーの打ち間違いは、回数だけを覚えて使います（くわしくは下の「覚えた打ち間違いの癖を消す」）", false)
            .dependsOn = TYPO_TAPS;
        bool(tap, TYPO_ZENZ, "Zenzにも確かめさせて、すぐ直す",
            "「打っている途中でも自動で直す」を強化します。Mozcが迷う打ち間違いもZenzが前後の言葉から判定し、はっきり自然になるときは次の拍を待たずに直します。"
                + "続きを打って違うと分かったら、元に戻します。\n"
                + "Zenzのモデルが入っていて、Zenzでの補正が動いているときに働きます。それ以外のときは、これまでどおりMozcだけで判定します", false)
            .dependsOn = TYPO_BEATS;
        choice(tap, TYPO_STRENGTH, "文の流れから直す強さ",
            "「打ち間違いを自動で直す」と「指の位置も見て自動で直す」の強さです。強いほど打ち間違いがよく直りますが、正しく打った言葉を直してしまうことも増えます", STRENGTH_NORMAL,
            a(STRENGTH_WEAK, STRENGTH_NORMAL, STRENGTH_STRONG), a("弱い", "普通", "強い"));
        bool(tap, TYPO_MARK, "直した文字に色をつける",
            "自動で直した文字を、文節の欄で少しの間、緑にします", true);

        Section conv = section("変換");
        choice(conv, "live_conversion_min_key_length", "ライブ変換を始める文字数", "2",
            a("1", "2", "3", "4"), a("1文字から", "2文字から", "3文字から", "4文字から"));
        choice(conv, "live_conversion_delay_msec", "ライブ変換の遅延", "0",
            a("0", "100", "200", "300", "500", "750", "1000", "1500", "2000", "3000"),
            a("なし（すぐ変換）", "0.1秒", "0.2秒", "0.3秒", "0.5秒", "0.75秒", "1秒", "1.5秒", "2秒", "3秒"));
        choice(conv, SPACE, "スペースキー", SPACE_MODE,
            a(SPACE_CANDIDATE, SPACE_HALF, SPACE_MODE, SPACE_MATCH, SPACE_FULL),
            a("候補を切り替える", "常に半角スペース", "入力モードに合わせる（日本語は全角、英語・記号は半角）",
                "直前の文字に合わせる（英数字の後は半角）", "常に全角スペース"));
        bool(conv, SPACE_SEGMENT, "文節を選んでいるときもスペースで確定",
            "オフにすると、文節を選んでいる間はスペースで候補を切り替えます（スペースキーが「候補を切り替える」のときは常に切り替え）", true);
        choice(conv, ENTER, "エンターキー",
            "入力中でないときは、どの設定でも普通に改行・送信します", ENTER_NEWLINE,
            a(ENTER_NEWLINE, ENTER_COMMIT, ENTER_SWIPE),
            a("確定して改行・送信（標準）", "確定のみ（✓と同じ）", "確定のみ（下スワイプで確定して改行）"));
        bool(conv, COMMIT_CONVERTED, "確定するときは変換してから",
            "ひらがなが残っているときにエンターや✓を押しても、変換した文字で確定します", true);
        bool(conv, HOLD_ON_DELETE, "消している間は変換しない",
            "バックスペースで消している間は、変換し直しません。助詞や送りがなだけを消したときは、漢字を残します。続きを打つと、また変換します", false);
        choice(conv, "punctuation_method", "句読点", "TOUTEN_KUTEN",
            a("TOUTEN_KUTEN", "COMMA_PERIOD", "TOUTEN_PERIOD", "COMMA_KUTEN"),
            a("、。", "，．", "、．", "，。"));
        choice(conv, "symbol_method", "記号", "CORNER_BRACKET_MIDDLE_DOT",
            a("CORNER_BRACKET_MIDDLE_DOT", "SQUARE_BRACKET_SLASH", "CORNER_BRACKET_SLASH", "SQUARE_BRACKET_MIDDLE_DOT"),
            a("「」・", "［］／", "「」／", "［］・"));
        choice(conv, "shift_key_mode_switch", "Shift キーでの切り替え", "ASCII_INPUT_MODE",
            a("ASCII_INPUT_MODE", "KATAKANA_INPUT_MODE", "OFF"), a("英字", "カタカナ", "切り替えない"));
        bool(conv, "auto_switch_composition_mode", "入力モードの自動切り替え",
            "特定の英単語を打ったときに英字入力に切り替えます", true);
        // No "use_auto_conversion" (句読点などで自動変換): the engine turns live conversion
        // off for it, and the strip is built on live conversion (mozcjni.cc forces it off).
        bool(conv, BRACKET_CURSOR, "括弧の中にカーソルを置く",
            "（）や【】に変換したとき、カーソルを括弧の間に移します", true);
        bool(conv, HALFWIDTH_ALNUM, "英数字を半角にする",
            "文の途中の英字や数字も半角で入力します。オフにすると Mozc 標準（入力中は全角）になります", true);
        bool(conv, "use_direct_commit", "句読点などで直接確定", null, false);
        // As the engine has it when nothing is stored (config_handler.cc): 。、？！「」.
        flags(conv, "direct_commit_key", "直接確定する文字", null, "207",
            a("1", "2", "4", "8", "16", "32", "64", "128", "256"),
            a("。", "、", "？", "！", "（", "）", "「", "」", "・")).dependsOn = "use_direct_commit";

        Section learn = section("学習");
        choice(learn, "history_learning_level", "学習", "DEFAULT_HISTORY",
            a("DEFAULT_HISTORY", "READ_ONLY", "NO_HISTORY"),
            a("学習する", "これまでの学習だけ使う", "学習しない"));
        bool(learn, "preserve_learning_on_commit_undo", "確定を取り消しても学習を残す",
            "オフなら、確定直後の取り消しでその学習も消します", false);

        Section suggest = section("予測");
        bool(suggest, "use_history_suggest", "入力履歴から予測", null, true);
        bool(suggest, "use_dictionary_suggest", "システム辞書から予測", null, true);
        bool(suggest, "use_realtime_conversion", "リアルタイム変換の候補", null, false);
        bool(suggest, "information_list_config.use_local_usage_dictionary", "用例辞書を使う", null, true);

        Section special = section("特殊変換");
        bool(special, "use_single_kanji_conversion", "単漢字", null, true);
        bool(special, "use_symbol_conversion", "記号", null, true);
        bool(special, "use_emoticon_conversion", "顔文字", null, true);
        bool(special, "use_emoji_conversion", "絵文字", null, false);
        bool(special, "use_t13n_conversion", "カタカナ英語→英語", null, true);
        bool(special, "use_zip_code_conversion", "郵便番号", null, true);
        bool(special, "use_spelling_correction", "スペル修正", null, true);
        bool(special, "use_calculator", "計算", null, true);
        bool(special, "use_number_conversion", "数字", null, true);
        bool(special, "use_date_conversion", "日付", null, true);

        Section zenz = section("Zenz（AI による変換補正）");
        final String zenzOn = "use_zenz_live_correction";
        bool(zenz, "use_zenz_live_correction", "Zenz で変換を補正する",
            "入力が止まると、文全体を言語モデルで変換し直します（端末内で動作）", false);
        Item[] deps = {
            choice(zenz, "zenz_live_correction_delay_msec", "補正を始めるまでの待ち時間", "700",
                a("300", "500", "700", "1000"), a("0.3秒", "0.5秒", "0.7秒", "1秒")),
            choice(zenz, "zenz_live_correction_min_key_length", "補正する最小の文字数", "2",
                a("2", "3", "4", "6"), a("2文字から", "3文字から", "4文字から", "6文字から")),
            bool(zenz, "use_zenz_careful_short_input", "短い入力は控えめに補正する",
                "1文節だけの変換は置き換えず、候補に出します。前に文があるときは、同音異義語だけを直します", true),
            bool(zenz, "defer_live_conversion_display_until_zenz_result", "補正の結果を待ってから表示",
                "途中の変換結果を見せず、補正後の結果だけを表示します", false),
            bool(zenz, "use_zenz_synthetic_candidate", "Mozc にない候補も採用", null, true),
            bool(zenz, "use_zenz_strict_reading_preservation", "読みを厳密に守る", null, false),
            bool(zenz, "allow_zenz_emoji_changes", "絵文字への補正を許す", null, false),
            bool(zenz, "use_zenz_feedback_learning", "補正の取り消しを学習する", null, true),
            bool(zenz, THREE_ZENZ_PREFIX, "途中入力で前の文節も見直す（実験的）",
                "文の途中や戻って打ち足したとき、編集中の語と前の文節も Zenz で変換し直します", false),
        };
        for (Item i : deps) i.dependsOn = zenzOn;
    }

    /**
     * The test build (Panta Debug). By its package, not MozkeyBridge.traceBuild(): that is known
     * only once the engine is bound, and this class can be loaded before.
     */
    static boolean debugBuild(Context ctx) {
        return "dev.mozkey.pixelboard".equals(ctx.getPackageName());
    }

    /** Whether the simple input mode is chosen; what this process runs in is InputMode's. */
    static boolean simple(Context ctx) {
        return MODE_SIMPLE.equals(string(ctx, INPUT_MODE, MODE_LIVE));
    }

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Map the previous Mesh switch to upstream's three-way setting once, before either UI opens. */
    static void migrateEnter(SharedPreferences prefs) {
        String old = "strip.enter_confirms";
        if (prefs.contains(ENTER) && !prefs.contains(old)) return;
        SharedPreferences.Editor edit = prefs.edit();
        if (!prefs.contains(ENTER)) {
            Object value = prefs.getAll().get(old);
            boolean confirm = value == null || Boolean.parseBoolean(value.toString());
            edit.putString(ENTER, confirm ? ENTER_COMMIT : ENTER_NEWLINE);
        }
        edit.remove(old).apply();
    }

    static String get(SharedPreferences p, Item item) {
        Object v = p.getAll().get(item.key);
        return v == null ? item.def : v.toString();
    }

    /** A BOOL setting of the screen as it is now: stored, or its default. */
    static boolean on(SharedPreferences p, String key) {
        for (Section s : SECTIONS) {
            for (Item i : s.items) if (i.key.equals(key)) return Boolean.parseBoolean(get(p, i));
        }
        return false;
    }

    static boolean bool(Context ctx, String key, boolean def) {
        Object v = prefs(ctx).getAll().get(key);
        return v == null ? def : Boolean.parseBoolean(v.toString());
    }

    static String string(Context ctx, String key, String def) {
        Object v = prefs(ctx).getAll().get(key);
        return v == null ? def : v.toString();
    }

    static int integer(Context ctx, String key, int def) {
        Object v = prefs(ctx).getAll().get(key);
        try {
            return v == null ? def : Integer.parseInt(v.toString());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** "field=value" lines for the engine: the settings the user changed, strip's own excluded. */
    static String engineText(Context ctx) {
        return liveText(ctx,0,false);
    }

    // Apply only to the current QWERTY session. Never edit the user's preferences.
    static String liveText(Context ctx,int pause,boolean keepReading) {
        StringBuilder b = new StringBuilder();
        Map<String, Object> all = new java.util.HashMap<>(prefs(ctx).getAll());
        if(pause>0){
            all.put("live_conversion_delay_msec",String.valueOf(pause));
            if(keepReading)all.put("use_zenz_strict_reading_preservation",true);
        }
        Tutorial.override(all);
        for (Map.Entry<String, Object> e : all.entrySet()) {
            if (e.getKey().startsWith("strip.") || e.getValue() == null) continue;
            b.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        }
        return b.toString();
    }

    private static SharedPreferences.OnSharedPreferenceChangeListener listener;

    /** Sends the settings to the engine now and whenever they change (in this process). */
    static void attach(Context ctx) {
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        migrateEnter(prefs(app));
        TapProfiles.warm(app);
        LiveTyping.resetSettings(app);
        if (listener != null) return;
        listener = (p, key) -> {
            if (key == null || !key.startsWith("strip.") || QWERTY_PAUSE.equals(key) ||
                    QWERTY_KEEP_READING.equals(key)) LiveTyping.resetSettings(app);
            MeltypeBridge.refreshSettings(app);
            if (QWERTY_LEARN.equals(key) || "history_learning_level".equals(key) ||
                    "use_history_suggest".equals(key)) QwertyLearning.init(app);
            if (key==null || key.startsWith("strip.qwerty_") || key.startsWith("strip.flick_") ||
                    "history_learning_level".equals(key) || "use_history_suggest".equals(key)) {
                QwertyLearning.invalidateGlides();
                SoftCommit.qwertyKey(null,false);
            }
            if (FitLayouts.DATA.equals(key)) {
                FitKeyboard.onSettingsChanged();
                return;
            }
            if (key != null && key.startsWith("strip.glass_")) {
                Glass.onSettingsChanged(app);
                return;
            }
            SegmentStrip.onSettingsChanged();
            if (GLIDE_EVAL.equals(key) || GLIDE_EVAL_PAIRS.equals(key)) Glide.onSettingsChanged();
            if (GLIDE_RESCORE.equals(key) && bool(app, GLIDE_RESCORE, false)) GlideLog.rescore(app);
        };
        prefs(app).registerOnSharedPreferenceChangeListener(listener);
    }

    private Settings() {}
}
