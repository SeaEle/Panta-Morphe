package dev.mozkey.bridge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Dialog;
import android.content.Intent;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import android.widget.TextView;
import dev.mozkey.bridge.meltype.LanguageMemory;
import java.io.File;
import java.lang.reflect.Field;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;

/** The settings' screens: the learned words, and that they open on older Androids. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w400dp-h800dp-xhdpi")
public class SettingsScreensTest {
    private LanguageMemory memory;

    @Before public void setUp() throws Exception {
        memory = new LanguageMemory(File.createTempFile("learned", ".tsv"));
        setMemory(memory);
    }

    @After public void tearDown() throws Exception {
        setMemory(null);
    }

    private static void setMemory(LanguageMemory m) throws Exception {
        Field f = MeltypeBridge.class.getDeclaredField("memory");
        f.setAccessible(true);
        f.set(null, m);
    }

    static TextView find(View v, String s) {
        if (v instanceof TextView && ((TextView) v).getText().toString().contains(s)) return (TextView) v;
        if (!(v instanceof ViewGroup)) return null;
        for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            TextView t = find(((ViewGroup) v).getChildAt(i), s);
            if (t != null) return t;
        }
        return null;
    }

    static boolean shows(View v, String s) {
        return find(v, s) != null;
    }

    /** Taps what says [s], or the row it is in. */
    private static void tap(View root, String s) {
        View v = find(root, s);
        assertNotNull("no " + s, v);
        while (!v.hasOnClickListeners()) v = (View) v.getParent();
        v.performClick();
        ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS);
    }

    private static View dialog() {
        Dialog d = ShadowDialog.getLatestDialog();
        assertTrue(d.isShowing());
        View v = d.getWindow().getDecorView();
        v.measure(View.MeasureSpec.makeMeasureSpec(700, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1400, View.MeasureSpec.AT_MOST));
        v.layout(0, 0, v.getMeasuredWidth(), v.getMeasuredHeight());
        return v;
    }

    @Test public void aLearnedWordIsDeletedAfterAQuestion() {
        memory.remember("mario", true, true, null);
        memory.remember("saga", false, true, null);
        SettingsActivity a = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        View root = a.getWindow().getDecorView();
        ShadowLooper.idleMainLooper(12, java.util.concurrent.TimeUnit.SECONDS);  // no dictionary here to wait for
        tap(root, "学習した日英の語を管理");
        View list = dialog();
        assertTrue(shows(list, "saga → 日本語"));
        tap(list, "mario → 英語");
        assertEquals(2, memory.count());  // not at the tap
        assertTrue(shows(dialog(), "「mario → 英語」を削除しますか？"));
        tap(dialog(), "キャンセル");
        assertEquals(2, memory.count());

        tap(root, "学習した日英の語を管理");
        tap(dialog(), "mario → 英語");
        tapButton("削除");
        assertEquals(1, memory.count());
        assertFalse(a.isFinishing());
        assertSame(root, a.getWindow().getDecorView());
        assertTrue(shows(root, "1 語を学習済み"));  // the same screen, where it was scrolled to

        tap(root, "学習した日英の語を管理");
        tap(dialog(), "すべて削除");
        assertEquals(1, memory.count());
        tapButton("削除");
        assertEquals(0, memory.count());
        assertTrue(shows(root, "学習した語はまだありません"));
        tap(root, "学習した日英の語を管理");
        assertTrue(shows(dialog(), "覚えた語はここに並びます"));
    }

    private static void tapButton(String s) {
        tapExactly(dialog(), s);
        ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS);
    }

    private static boolean tapExactly(View v, String s) {
        if (v instanceof TextView && ((TextView) v).getText().toString().equals(s)) return v.performClick();
        if (v instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
                if (tapExactly(((ViewGroup) v).getChildAt(i), s)) return true;
            }
        }
        return false;
    }

    private static SettingsActivity home() {
        return Robolectric.buildActivity(SettingsActivity.class).setup().get();
    }

    private static View button(View root, String label) {
        View v = exactLabel(root, label);
        assertNotNull("no " + label, v);
        while (!v.hasOnClickListeners()) v = (View) v.getParent();
        return v;
    }

    private static void pick(View root, String label) {
        View v = button(root, label);
        assertTrue(label, v.isEnabled() && v.getVisibility() == View.VISIBLE);
        assertTrue(v.performClick());
        ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS);
    }

    private static SettingsActivity open(SettingsActivity from, String label) {
        pick(from.getWindow().getDecorView(), label);
        Intent launch = org.robolectric.Shadows.shadowOf(from).getNextStartedActivity();
        assertNotNull(launch);
        assertEquals(SettingsActivity.class.getName(), launch.getComponent().getClassName());
        return Robolectric.buildActivity(SettingsActivity.class, launch).setup().get();
    }

    private static SettingsActivity correction() {
        return open(home(), "打ち間違い補正");
    }

    @Test
    @Config(sdk = 34, qualifiers = "w360dp-h760dp-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void rendersInputPages() throws Exception {
        render(360, 760, "input-settings.png");
    }

    @Test
    @Config(sdk = 34, qualifiers = "w320dp-h640dp-night-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void rendersNarrowNightPages() throws Exception {
        render(320, 640, "input-settings-night.png");
    }

    private void render(int w, int h, String name) throws Exception {
        SettingsActivity start = home();
        SettingsActivity c = open(start, "打ち間違い補正");
        SettingsActivity[] pages = {start, c, open(start, "グライド入力と削除"),
                open(c, "QWERTYの詳細"), open(c, "12キーの詳細")};
        android.graphics.Bitmap out = android.graphics.Bitmap.createBitmap(
                w * pages.length, h, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(out);
        for (int i = 0; i < pages.length; i++) {
            View v = pages[i].getWindow().getDecorView();
            v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
            v.layout(0, 0, w, h);
            String[][] labels = {
                {"打ち間違い補正", "グライド入力と削除", "日本語と英語、方言、学習と調整", "QWERTYと12キーの設定"},
                {"QWERTYの詳細", "12キーの詳細", "待ち時間、指のずれ、補正の強さ", "フリック、補正、個別の学習"},
                {"日本語のグライド入力", "指の動きで候補を追加", "学習した語も候補に", "12キー（試験版）", "グライド入力"},
                {"隣の文字も候補に出す", "数字の押し間違い"},
                {"フリックのずれを補う", "候補の順番を調整"}
            };
            for (String label : labels[i]) {
                TextView text = exactLabel(v, label);
                assertNotNull(label, text);
                assertEquals(label, 1, text.getLineCount());
            }
            canvas.save();
            canvas.translate(w * i, 0);
            canvas.clipRect(0, 0, w, h);
            v.draw(canvas);
            canvas.restore();
        }
        File dest = new File("build", name);
        dest.getParentFile().mkdirs();
        try (java.io.FileOutputStream stream = new java.io.FileOutputStream(dest)) {
            assertTrue(out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream));
        }
    }

    @Test public void simpleModeAndAnUnknownPageUseTheMainMenu() {
        SettingsActivity a = home();
        Intent request = new Intent(a, SettingsActivity.class)
                .putExtra("dev.mozkey.bridge.inputPage", "other");
        View root = Robolectric.buildActivity(SettingsActivity.class, request).setup().get().getWindow().getDecorView();
        assertTrue(shows(root, "入力方式"));
        Settings.prefs(a).edit().putString(Settings.INPUT_MODE, Settings.MODE_SIMPLE).apply();
        request.putExtra("dev.mozkey.bridge.inputPage", "CORRECTION");
        View simple = Robolectric.buildActivity(SettingsActivity.class, request).setup().get().getWindow().getDecorView();
        assertTrue(shows(simple, "入力方式"));
        assertFalse(shows(simple, "打ち間違い補正"));
        assertFalse(shows(simple, "日本語（ローマ字）"));
    }

    @Test public void swipeChildrenAndLearningFollowTheirOwnParents() {
        SettingsActivity a = open(home(), "グライド入力と削除");
        View root = a.getWindow().getDecorView();
        pick(root, "日本語のグライド入力");
        pick(dialog(), "オフ");
        pick(root, "グライド入力");
        View v = button(root, "グライド入力");
        assertTrue(v.createAccessibilityNodeInfo().isChecked());
        assertTrue(v.createAccessibilityNodeInfo().isCheckable());
        ViewGroup rows = (ViewGroup) v.getParent();
        View personal = rows.getChildAt(rows.indexOfChild(v) + 1);
        assertTrue(shows(personal, "学習した語も候補に"));
        pick(personal, "学習した語も候補に");
        assertFalse(Settings.on(Settings.prefs(a), Settings.FLICK_TRACE_PERSONAL));
        assertTrue(Settings.on(Settings.prefs(a), Settings.QWERTY_PERSONAL_GLIDE));
        Settings.prefs(a).edit().putString(Settings.FLICK_LEARN, "off").apply();
        assertFalse(personal.isEnabled());
        assertTrue(shows(personal, "12キーの学習がオフです"));
        pick(root, "グライド入力");
        assertEquals(View.GONE, personal.getVisibility());
        assertFalse(v.createAccessibilityNodeInfo().isChecked());
    }

    @Test public void onlyTwoEntriesAndNoSideEffectsOnOpen() {
        SettingsActivity a = home();
        View root = a.getWindow().getDecorView();
        assertFalse(shows(root, "日本語（ローマ字）"));
        assertFalse(shows(root, "12キー（試験版）"));
        assertFalse(shows(root, "日本語のグライド入力"));
        assertTrue(shows(root, "Mozc で候補を選び直す"));
        Settings.prefs(a).edit().putString(Settings.QWERTY_JA, "auto")
                .putString(Settings.FLICK_JA, "off").putString(Settings.FLICK_DIALECT, "off")
                .putBoolean(Settings.QWERTY_LITE, true).putString(Settings.QWERTY_DEEP, "on")
                .putBoolean(Settings.SWIPE_DELETE, false).putString(Settings.SWIPE_STEP, "wide")
                .putString(Settings.FLICK_STEP, "short").apply();
        java.util.Map<String, ?> saved = Settings.prefs(a).getAll();
        SettingsActivity c = open(a, "打ち間違い補正");
        View correction = c.getWindow().getDecorView();
        assertTrue(shows(correction, "QWERTYだけ"));
        assertTrue(shows(correction, "確定時に自動補正"));
        assertFalse(shows(correction, "ライブ変換までの待ち時間"));
        View roman = open(c, "QWERTYの詳細").getWindow().getDecorView();
        assertNotNull(exactLabel(roman, "軽量"));
        open(c, "12キーの詳細");
        View gestures = open(a, "グライド入力と削除").getWindow().getDecorView();
        assertTrue(shows(gestures, "短め"));
        assertTrue(shows(gestures, "補正の処理量が「軽量」"));
        assertFalse(button(gestures, "指の動きで候補を追加").isEnabled());
        assertEquals(saved, Settings.prefs(a).getAll());
    }

    @Test public void qwertyModeCanBeChangedIndependently() {
        SettingsActivity a = correction();
        View root = a.getWindow().getDecorView();
        pick(root, "日本語（ローマ字）");
        assertTrue(shows(dialog(), "数字を文字に直すには候補を選びます"));
        pick(dialog(), "確定時に自動補正");
        pick(root, "英語");
        pick(dialog(), "オフ");
        assertEquals("off", Settings.string(a, Settings.QWERTY_EN, "suggest"));
        assertEquals("auto", Settings.string(a, Settings.QWERTY_JA, "suggest"));
    }

    @Test public void livePauseIsSeparateFromExistingSettings() {
        SettingsActivity a = open(correction(), "QWERTYの詳細");
        View root = a.getWindow().getDecorView();
        pick(root, "ライブ変換までの待ち時間");
        pick(dialog(), "0.65秒");
        assertEquals(650, LiveTyping.millis(a));
        pick(root, "ライブ変換までの待ち時間");
        pick(dialog(), "追加の待ち時間なし");
        assertEquals(0, LiveTyping.millis(a));
        assertFalse(button(root, "入力途中の読みを保つ").isEnabled());
        assertTrue(shows(root, "待ち時間を設定すると使えます"));
        pick(root, "ライブ変換までの待ち時間");
        pick(dialog(), "0.25秒");
        assertTrue(button(root, "入力途中の読みを保つ").isEnabled());
        assertTrue(Settings.on(Settings.prefs(a), Settings.QWERTY_KEEP_READING));
        assertFalse(Settings.prefs(a).contains("live_conversion_delay_msec"));
    }

    private static TextView exactLabel(View v,String value){
        if(v instanceof TextView && value.contentEquals(((TextView)v).getText()))return (TextView)v;
        if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++){
            TextView child=exactLabel(((ViewGroup)v).getChildAt(i),value);
            if(child!=null)return child;
        }
        return null;
    }

    @Test public void changeJapaneseStrengthAndGlideFromSettings() {
        SettingsActivity a = open(correction(), "QWERTYの詳細");
        View root = a.getWindow().getDecorView();
        pick(root, "補正の処理量");
        pick(dialog(), "詳しく調べる");
        assertTrue(QwertyInput.deepEnabled(a, false, false));
        pick(root, "補正の処理量");
        pick(dialog(), "軽量");
        assertEquals("on", Settings.string(a, Settings.QWERTY_DEEP, "auto"));
        assertTrue(Settings.on(Settings.prefs(a), Settings.QWERTY_LITE));
        pick(root, "補正の処理量");
        pick(dialog(), "標準");
        assertFalse(Settings.on(Settings.prefs(a), Settings.QWERTY_LITE));
        assertFalse(QwertyInput.deepEnabled(a, false, true));
        pick(root, "前後の文字からミスを推定");
        assertFalse(Settings.bool(a, Settings.QWERTY_NET, true));
        pick(root, "日本語の補正を強化");
        assertFalse(Settings.bool(a, Settings.QWERTY_STRONG, true));
        assertFalse(button(root, "前後の文字からミスを推定").isEnabled());
        View gestures = open(home(), "グライド入力と削除").getWindow().getDecorView();
        pick(gestures, "日本語のグライド入力");
        pick(dialog(), "オフ");
        assertEquals(View.GONE, button(gestures, "指の動きで候補を追加").getVisibility());
        assertFalse(Glide.glideEnabled(a, true));
        pick(gestures, "日本語のグライド入力");
        pick(dialog(), "オン");
        assertTrue(Glide.glideEnabled(a, false));
        assertEquals(View.VISIBLE, button(gestures, "指の動きで候補を追加").getVisibility());
    }

    @Test public void phraseDeleteCanBeAdjustedFromTheLiveSettingsScreen() {
        SettingsActivity a = open(home(), "グライド入力と削除");
        View root = a.getWindow().getDecorView();
        assertTrue(Settings.on(Settings.prefs(a), Settings.SWIPE_DELETE));
        pick(root, "QWERTYのスワイプ距離");
        assertTrue(shows(root, "削除キーを左にスワイプして削除"));
        assertTrue(shows(dialog(), "すぐに消えます"));
        assertTrue(shows(dialog(), "戻した分だけ復元します"));
        pick(dialog(), "長め");
        pick(root, "QWERTYのスワイプ距離");
        pick(dialog(), "オフ");
        assertFalse(Settings.on(Settings.prefs(a), Settings.SWIPE_DELETE));
        assertEquals("wide", Settings.string(a, Settings.SWIPE_STEP, "normal"));
        pick(root, "QWERTYのスワイプ距離");
        pick(dialog(), "短め");
        assertTrue(Settings.on(Settings.prefs(a), Settings.SWIPE_DELETE));
        assertEquals("short", Settings.string(a, Settings.SWIPE_STEP, "normal"));
        assertEquals("follow", Settings.string(a, Settings.GLIDE_MODE, "follow"));
    }

    @Test public void twelveKeySettingsIndependentOfQwerty() {
        SettingsActivity a = correction();
        View root = a.getWindow().getDecorView();
        pick(root, "日本語（かな）");
        pick(dialog(), "確定時に自動補正");
        assertEquals("auto", Settings.string(a, Settings.FLICK_JA, "suggest"));
        assertEquals("suggest", Settings.string(a, Settings.QWERTY_JA, "suggest"));
        pick(root, "英語（ABC）");
        pick(dialog(), "オフ");
        assertEquals("off", Settings.string(a, Settings.FLICK_EN, "suggest"));
        pick(root, "方言の候補");
        pick(dialog(), "QWERTYだけ");
        assertEquals("off", Settings.string(a, Settings.FLICK_DIALECT, "all"));
        assertEquals(RegionalJapanese.ALL, Settings.string(a, Settings.QWERTY_DIALECT, "off"));
        pick(root, "方言の候補");
        pick(dialog(), "12キーだけ");
        assertEquals("off", Settings.string(a, Settings.QWERTY_DIALECT, "all"));
        assertEquals(RegionalJapanese.ALL, Settings.string(a, Settings.FLICK_DIALECT, "off"));
        View flick = open(a, "12キーの詳細").getWindow().getDecorView();
        pick(flick, "12キーの学習");
        pick(dialog(), "学習済みの語だけ使う");
        assertEquals("read", Settings.string(a, Settings.FLICK_LEARN, "follow"));
        View gestures = open(home(), "グライド入力と削除").getWindow().getDecorView();
        pick(gestures, "12キーのスワイプ距離");
        pick(dialog(), "長め");
        assertEquals("wide", Settings.string(a, Settings.FLICK_STEP, "normal"));
        assertFalse(Settings.on(Settings.prefs(a), Settings.FLICK_TRACE));
        pick(gestures, "グライド入力");
        assertTrue(Settings.on(Settings.prefs(a), Settings.FLICK_TRACE));
        pick(gestures, "12キーのスワイプ距離");
        pick(dialog(), "オフ");
        assertFalse(Settings.on(Settings.prefs(a), Settings.FLICK_DELETE));
        assertTrue(Settings.on(Settings.prefs(a), Settings.SWIPE_DELETE));
    }

    @Test public void correctionLearningControlsAndDeleteConfirmation() {
        SettingsActivity a = correction();
        View root = a.getWindow().getDecorView();
        View roman = open(a, "QWERTYの詳細").getWindow().getDecorView();
        pick(roman, "数字の押し間違い");
        assertFalse(Settings.bool(a, Settings.QWERTY_NUMBERS, true));
        pick(roman, "指のずれの調整を使う");
        assertFalse(Settings.bool(a, Settings.QWERTY_FIT, true));
        assertTrue(Settings.bool(a, Settings.QWERTY_TOUCH, true));
        pick(root, "補正の学習");
        pick(dialog(), "学習済みの語だけ使う");
        assertEquals("read", Settings.string(a, Settings.QWERTY_LEARN, "learn"));
        pick(root, "補正の学習");
        pick(dialog(), "オフ");
        assertFalse(button(roman, "指のずれの調整を使う").isEnabled());
        pick(root, "学習データを管理");
        pick(dialog(), "すべて削除");
        assertTrue(shows(dialog(), "補正で学習した単語、選択、指のずれの調整をすべて削除しますか？"));
        tap(dialog(), "キャンセル");
        assertEquals("off", Settings.string(a, Settings.QWERTY_LEARN, "learn"));
    }


    @Test public void thousandsOfLearnedWords() {
        for (int i = 0; i < 1500; i++) {
            memory.remember("w" + (char) ('a' + i / 676) + (char) ('a' + i / 26 % 26) + (char) ('a' + i % 26), true, true, null);
        }
        SettingsActivity a = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        tap(a.getWindow().getDecorView(), "学習した日英の語を管理");
        View d = dialog();
        ListView l = list(d);
        assertEquals(1500, l.getCount());
        assertTrue("" + l.getChildCount(), l.getChildCount() > 3 && l.getChildCount() < 40);
        TextView close = find(d, "閉じる");  // under the list, on the screen
        Rect r = new Rect();
        close.getDrawingRect(r);
        ((ViewGroup) d).offsetDescendantRectToMyCoords(close, r);
        assertTrue(r + " in " + d.getHeight(), r.bottom <= d.getHeight() && r.height() > 0);
    }

    private static ListView list(View v) {
        if (v instanceof ListView) return (ListView) v;
        if (!(v instanceof ViewGroup)) return null;
        for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            ListView l = list(((ViewGroup) v).getChildAt(i));
            if (l != null) return l;
        }
        return null;
    }

    private void openAll() {
        ActivityController<SettingsActivity> s = Robolectric.buildActivity(SettingsActivity.class).setup();
        View root = s.get().getWindow().getDecorView();
        assertTrue(shows(root, "日本語入力"));
        tap(root, "キーの長押し");
        assertTrue(shows(dialog(), "キーの長押し"));
        ShadowDialog.getLatestDialog().dismiss();
        s.recreate().pause().stop().destroy();
        for (int screen : new int[] {TutorialActivity.HUB, TutorialActivity.WELCOME, 0}) {
            Intent i = new Intent(RuntimeEnvironment.getApplication(), TutorialActivity.class)
                .putExtra(TutorialActivity.SCREEN, screen);
            Robolectric.buildActivity(TutorialActivity.class, i).setup().pause().stop().destroy();
        }
    }

    /** Older than Android 10, whose own classes are not here: it has none of the newer calls either. */
    @Test @Config(sdk = 28) public void openOnAndroid9() {
        openAll();
    }

    @Test @Config(sdk = 30) public void openOnAndroid11() {
        openAll();
    }

    @Test public void openOnAndroid14() {
        openAll();
    }
}
