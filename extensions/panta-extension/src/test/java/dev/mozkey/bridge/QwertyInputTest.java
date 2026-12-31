// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import static org.junit.Assert.*;
import static dev.mozkey.bridge.QwertyCorrection.Language.*;
import android.app.Activity;
import android.inputmethodservice.InputMethodService;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.MotionEvent;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.FrameLayout;
import android.widget.TextView;
import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.meltype.RomajiDetector;
import java.util.Locale;
import java.io.File;
import java.lang.reflect.Field;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

/** Synthetic editors and keyboard views only. No device, app data or user dictionary. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w400dp-h800dp-mdpi", manifest = Config.NONE)
public class QwertyInputTest {
    public static class Ime extends InputMethodService {
        EditorInfo info = normal();
        InputConnection active;
        Runnable reply;
        @Override public void onUpdateSelection(int os,int oe,int ns,int ne,int cs,int ce) {
            if (reply!=null) reply.run();
        }
        @Override public InputConnection getCurrentInputConnection() { return active; }
        @Override public EditorInfo getCurrentInputEditorInfo() { return info; }
    }
    private static EditorInfo normal() {
        EditorInfo e = new EditorInfo();
        e.packageName = "test.editor";
        e.inputType = InputType.TYPE_CLASS_TEXT;
        return e;
    }
    private static QwertyCorrection model;
    private Ime ime;
    private InputConnection ic;
    private BaseInputConnection editor;
    private Activity host;
    private View root;
    private FrameLayout keys;
    private QwertyLearning.Session local;
    private File testDb;
    private javax.crypto.SecretKey secret;

    private static Field field(Class<?> cls, String name) throws Exception {
        Field f = cls.getDeclaredField(name); f.setAccessible(true); return f;
    }

    @BeforeClass public static void dictionary() throws Exception {
        model = new QwertyCorrection(DictionaryLoader.fromZipFile(new File(System.getProperty(
            "qwerty.dict", "../../patches/src/main/resources/panta/meltype/meltype_dict.zip"))));
    }
    @Before public void start() throws Exception {
        ime = Robolectric.buildService(Ime.class).get();
        field(SegmentStrip.class, "service").set(null, ime);
        field(QwertyInput.class, "model").set(null, model);
        Settings.prefs(ime).edit().clear().commit();
        InputMode.forget();
        connection();
    }
    private void connection() {
        editor = new BaseInputConnection(new View(ime), true);
        ic = SoftCommit.wrap(editor);
        SoftCommit.fixSelection(0, 0, 0, 0, -1, -1);
    }
    private void flushed() throws Exception {
        java.util.concurrent.ExecutorService worker=(java.util.concurrent.ExecutorService)
                field(QwertyLearning.class,"worker").get(null);
        worker.submit(() -> {}).get(10,java.util.concurrent.TimeUnit.SECONDS);
    }
    private void dictionarySession() throws Exception {
        flushed();
        if (testDb==null) {
            testDb=new File(ime.getNoBackupFilesDir(),"synthetic-"+java.util.UUID.randomUUID()+".db");
            javax.crypto.KeyGenerator gen=javax.crypto.KeyGenerator.getInstance("AES");
            gen.init(256);
            secret=gen.generateKey();
        }
        if (local!=null) local.db.close();
        local=new QwertyLearning.Session(new WordDatabase(testDb,secret));
        field(QwertyLearning.class,"current").set(null,local);
    }
    @After public void close() throws Exception {
        SoftCommit.qwertyKey(null, false);
        ic.finishComposingText();
        if (local!=null) {
            flushed();
            field(QwertyLearning.class,"current").set(null,null);
            local.db.close();
            android.database.sqlite.SQLiteDatabase.deleteDatabase(testDb);
        }
        if (host != null) host.finish();
        ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS);
        field(SoftCommit.class, "current").set(null, null);
        field(SoftCommit.class, "currentTarget").set(null, null);
        field(SegmentStrip.class, "service").set(null, null);
        // The IME keeps the last keyboard across editors. Don't let a later test
        // post renders to the strip of a finished synthetic keyboard.
        if (host != null) {
            for (String name : new String[]{"wrapper", "strip", "gboardView", "correctionRow"})
                field(SegmentStrip.class, name).set(null, null);
            for (String name : new String[]{"frame", "gboard", "sampleKey", "gesture", "overlay"})
                field(Glide.class, name).set(null, null);
        }
        field(QwertyInput.class, "model").set(null, null);
        Settings.prefs(ime).edit().clear().commit();
    }
    private String text() { return editor.getEditable().toString(); }

    @Test public void romajiPausesStartAtLastKeyAndStayOutOfOtherLayouts() throws Exception {
        keyboard(true,false);
        String original=Settings.engineText(ime);
        String raw=japaneseTaps("KONNIRIJA",false);
        assertEquals(raw,text());
        assertTrue(LiveTyping.active(ime));
        assertTrue(LiveTyping.protects(ime));
        assertEquals(original,Settings.engineText(ime));
        long now=android.os.SystemClock.uptimeMillis();
        LiveTyping.Ticket first=new LiveTyping.Ticket(ime);
        assertTrue(first.guarded);
        assertTrue(first.current(ime));
        ShadowLooper.idleMainLooper(310,java.util.concurrent.TimeUnit.MILLISECONDS);
        SoftCommit.qwertyKey(JAPANESE,false,'a',(char)0);
        assertFalse(first.current(ime));
        LiveTyping.Ticket later=new LiveTyping.Ticket(ime);
        assertTrue(later.due(now+310,0)>=now+710);
        assertTrue(later.due(now+310,750)>=now+1060);
        SoftCommit.flickKey(JAPANESE);
        assertFalse(LiveTyping.active(ime));
        assertFalse(later.current(ime));
        SoftCommit.qwertyKey(JAPANESE,false,'a',(char)0);
        assertTrue(LiveTyping.active(ime));
        SoftCommit.qwertyKey(ENGLISH,false,'a',(char)0);
        assertFalse(LiveTyping.active(ime));
    }

    @Test public void originalTimerStillUsesFirstDeadlineOnOtherLayouts(){
        SoftCommit.flickKey(JAPANESE);
        LiveTyping.Ticket ticket=new LiveTyping.Ticket(ime);
        assertFalse(ticket.guarded);
        SoftCommit.newTouch();
        SoftCommit.flickKey(JAPANESE);
        assertTrue(ticket.enginePoll(ime));
        assertFalse(ticket.current(ime));
        connection();
        assertFalse(ticket.enginePoll(ime));
        LiveTyping.tap(ime);
        LiveTyping.Ticket ja=new LiveTyping.Ticket(ime);
        LiveTyping.tap(ime);
        assertFalse(ja.enginePoll(ime));
    }

    @Test public void liveDelayOverridesRemainTransientAndRespectLongerWait() {
        mode("live_conversion_delay_msec","1500");
        mode("live_conversion_min_key_length","3");
        Settings.prefs(ime).edit().putBoolean("use_zenz_strict_reading_preservation",false).commit();
        assertEquals(1500,LiveTyping.millis(ime));
        String cfg=Settings.liveText(ime,1500,true);
        assertTrue(cfg.contains("live_conversion_delay_msec=1500\n"));
        assertTrue(cfg.contains("live_conversion_min_key_length=3\n"));
        assertTrue(cfg.contains("use_zenz_strict_reading_preservation=true\n"));
        assertFalse(cfg.contains("use_zenz_strict_reading_preservation=false"));
        assertTrue(Settings.engineText(ime).contains("use_zenz_strict_reading_preservation=false\n"));
        mode(Settings.QWERTY_PAUSE,"0");
        LiveTyping.tap(ime);
        assertFalse(LiveTyping.active(ime));
        assertEquals(0,LiveTyping.millis(ime));
        assertEquals(175,LiveTyping.nextCadence(175,18));
        assertEquals(175,LiveTyping.nextCadence(175,1700));
        assertEquals(230,LiveTyping.nextCadence(175,340));
        assertTrue(LiveTyping.unfinished("にほんg"));
        assertTrue(LiveTyping.unfinished("にゅうｒｙ"));
        assertFalse(LiveTyping.unfinished("かくにn"));
        assertFalse(LiveTyping.unfinished("にほんご"));
    }

    @Test public void staleNativeTicketsCannotCrossRestartsOrProtectedFields(){
        LiveTyping.tap(ime);
        LiveTyping.Ticket first=new LiveTyping.Ticket(ime);
        assertTrue(first.current(ime));
        connection();
        assertFalse(first.current(ime));
        LiveTyping.tap(ime);
        LiveTyping.Ticket second=new LiveTyping.Ticket(ime);
        assertTrue(second.current(ime));
        ime.info=normal();
        assertFalse(second.current(ime));
        LiveTyping.tap(ime);
        LiveTyping.Ticket third=new LiveTyping.Ticket(ime);
        ime.info.imeOptions=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
        assertFalse(third.current(ime));
        LiveTyping.tap(ime);
        assertFalse(LiveTyping.active(ime));
        ime.info=normal();
        ime.info.inputType|=InputType.TYPE_TEXT_VARIATION_PASSWORD;
        LiveTyping.tap(ime);
        assertFalse(LiveTyping.active(ime));
        ime.info=normal();
        LiveTyping.tap(ime);
        LiveTyping.Ticket last=new LiveTyping.Ticket(ime);
        SegmentStrip.onSentenceClosed();
        assertFalse(last.current(ime));
        LiveTyping.tap(ime);
        ShadowLooper.idleMainLooper();
        assertTrue(LiveTyping.active(ime));
    }

    @Test public void manualChoiceInvalidatesEarlierCallbacksAndRequiresReadingAndSurface(){
        LiveTyping.tap(ime);
        QwertyInput draft=new QwertyInput();
        draft.key(ime,JAPANESE,false,'n',(char)0);
        draft.compose(ime,"かくにn","かくにn",false);
        assertFalse(draft.awaitingChoice(ime,"かくにn",true));
        assertTrue(draft.sameNativeCommit("確認","確認\tかくにん\n"));
        assertTrue(draft.sameNativeCommit("書くにん","書く\tかく\nにん\tにん"));
        assertFalse(draft.sameNativeCommit("確認","確認\tかくしん"));
        assertFalse(draft.sameNativeCommit("確信","確認\tかくにん"));
        assertFalse(draft.sameNativeCommit("確認","確認\tかくにん\n余計"));
        assertFalse(draft.sameNativeCommit("確認","確認\tかくにん\tx"));
        assertFalse(draft.sameNativeCommit("確認",""));
    }

    @Test public void protectedStockSuggestionOnlyAppendsAndCannotAutoReplace() {
        mode(Settings.QWERTY_JA,"auto");
        LiveTyping.tap(ime);
        QwertyInput draft=new QwertyInput();
        draft.key(ime,JAPANESE,false,'u',(char)0);
        draft.compose(ime,"ありがとう","ありがとう",false);
        assertFalse(draft.stockOption(ime,"ありがとう","ありがと","arigatou\tありがたい"));
        assertFalse(draft.stockOption(ime,"ありがとう","ありがとう","malformed"));
        assertFalse(draft.stockOption(ime,"ありがとう","ありがとう","arigatou\tありがたい\tmore"));
        assertFalse(draft.stockOption(ime,"ありがとう","ありがとう","arigatou\t1234"));
        assertTrue(draft.stockOption(ime,"ありがとう","ありがとう","arigatou\tありがたい"));
        assertFalse(draft.choice().selected);
        assertEquals("ありがとう",draft.commit(ime,"ありがとう","ありがとう",true,false).value);
    }

    @Test public void explicitDraftIsFixedBeforePendingEngineChanges()throws Exception{
        keyboard(true,false);
        String shown=japaneseTaps("KONNIRIJA",false);
        LiveTyping.Ticket late=new LiveTyping.Ticket(ime);
        assertTrue(late.current(ime));
        tapVisibleForm("こんにちは");
        assertFalse(late.current(ime));
        SoftCommit.qwertyKey(null,true);
        assertTrue(ic.commitText(shown,1));
        assertEquals("こんにちは",text());
    }
    private void mode(String key, String value) { Settings.prefs(ime).edit().putString(key, value).commit(); }
    private void type(QwertyCorrection.Language lang, String... drafts) {
        for (String draft : drafts) {
            SoftCommit.qwertyKey(lang, false);
            assertTrue(ic.setComposingText(draft, 1));
        }
    }
    private void space(String s) {
        SoftCommit.qwertyKey(null, true);
        ic.commitText(s, 1);
        ic.commitText(" ", 1);
    }

    @Test public void englishMultipleMistakesAreManualAndKeepTitleCase() throws Exception {
        keyboard(false,false);
        mode(Settings.QWERTY_EN,"auto");
        for (String[] pair:new String[][]{{"Kryboarf","Keyboard"},{"kyboarf","keyboard"},
                {"seettings","settings"},{"jeklo","hello"}}) {
            String raw=pair[0];
            for (int i=1;i<=raw.length();i++) type(ENGLISH,raw.substring(0,i));
            QwertyInput.Choice chip=SoftCommit.qwertyChoice();
            assertNotNull(raw,chip);
            assertEquals(pair[1],chip.replacement);
            assertFalse(chip.selected);
            assertEquals(raw,text());
            boolean select=!"seettings".equals(raw);
            if (select) tapVisibleForm(pair[1]);
            space(raw);
            assertEquals((select?pair[1]:raw)+" ",text());
            connection();
        }
        mode(Settings.QWERTY_EN,"off");
        type(ENGLISH,"kryboarf");
        assertNull(SoftCommit.qwertyChoice());
        space("kryboarf");
        assertEquals("kryboarf ",text());
    }

    @Test public void englishPrefixesAndTechnicalCompoundsAreLeftIntact() {
        for (String s:new String[]{"Gboard","gboard","SwiftKey","swiftkey","GitHub","UIUX",
                "OpenAI","Pixel10Pro","kotlin","docker","application","developmen","keyboar",
                "https://keyboard.invalid","id_example","tcp1234","typescript","fooBar"})
            assertNull(s,model.suggest(ENGLISH,s));
    }

    @Test public void englishAutoIsDeferredUntilSpaceAndPreservesCase() {
        mode(Settings.QWERTY_EN, "auto");
        type(ENGLISH, "H", "He", "Hel", "Hell", "Hellp");
        assertEquals("Hellp", text());
        assertEquals("Hello", SoftCommit.qwertyChoice().replacement);
        space("Hellp");
        assertEquals("Hello ", text());
        assertNull(SoftCommit.qwertyChoice());
    }

    @Test public void tiesAndWeakMatchesNeverAutoCommit() {
        mode(Settings.QWERTY_EN, "auto");
        for (String s : new String[]{"wajt", "tedt", "senf"}) assertNull(s, model.suggest(ENGLISH,s));
        type(ENGLISH, "helo");
        assertFalse(SoftCommit.qwertyChoice().selected);
        space("helo");
        assertEquals("helo ", text());
    }

    @Test public void typingFurtherCancelsTheOldCandidate() {
        mode(Settings.QWERTY_EN, "auto");
        type(ENGLISH, "wrold");
        assertTrue(SoftCommit.qwertyChoice().selected);
        type(ENGLISH, "wrold2");
        assertNull(SoftCommit.qwertyChoice());
        space("wrold2");
        assertEquals("wrold2 ", text());
    }
    @Test public void sameWordCorrectedWithTextAttributeAndPunctuation() {
        mode(Settings.QWERTY_EN, "auto");
        SoftCommit.qwertyKey(ENGLISH, false);
        ic.setComposingText("wrold", 1, null);
        ic.commitText("wrold!", 1, null);
        assertEquals("world!", text());
    }
    @Test public void realWordNotReplacedAndAmbiguousOrPrivateInputNotSuggested() {
        for (String word : new String[]{"form", "from", "their", "the", "NASA", "iPhone", "xx@example.com",
                 "github.com", "https://wrold", "a1b2", "x", "ok", "A_B", "abc-xyz", "help", "hello", "👍"})
            assertNull(word, model.suggest(ENGLISH, word));
        for (String word : new String[]{"ありがとう", "おはよう", "こんにちは", "こんにちは。", "日本語", "hello", "おk1", "ABC"})
            assertNull(word, model.suggest(JAPANESE, word));
        assertNull(model.suggest(ENGLISH, "ありがとい"));
    }
    @Test public void japaneseNeighborsTranspositionAndLostVowel() {
        assertEquals("ありがとう", model.suggest(JAPANESE, "ありがｔぷ").value);
        assertEquals("ありがとう", model.suggest(JAPANESE, "ありがつお").value);
        assertEquals("できること", model.suggest(JAPANESE, "できrこと").value);
        assertEquals("おはよう", model.suggest(JAPANESE, "おはよい").value);
        mode(Settings.QWERTY_JA, "auto");
        type(JAPANESE, "あ", "あり", "ありが", "ありがつ", "ありがつお");
        assertEquals("ありがつお", text());
        SoftCommit.qwertyKey(null, true);
        ic.finishComposingText();
        assertEquals("ありがとう", text());
    }
    @Test public void gboardExplicitCandidateTakesPriority() {
        mode(Settings.QWERTY_JA, "auto");
        type(JAPANESE, "ありがつお");
        ic.commitText("有難う", 1);
        assertEquals("有難う", text());
    }
    @Test public void liveKanjiIsNeverRewrittenAutomatically() {
        mode(Settings.QWERTY_JA, "auto");
        type(JAPANESE, "日本ふぉ");
        SoftCommit.qwertyReading("日本ふぉ", "にほんふぉ");
        assertFalse(SoftCommit.qwertyChoice().selected);
        space("日本ふぉ");
        assertEquals("日本ふぉ\u3000", text()); // original Panta Japanese spacing
    }
    @Test public void userCanKeepOriginalDespiteAuto() {
        mode(Settings.QWERTY_EN, "auto");
        type(ENGLISH, "teh");
        QwertyInput.Choice choice = SoftCommit.qwertyChoice();
        assertTrue(choice.selected);
        assertTrue(SoftCommit.qwertySelect(choice, false));
        space("teh");
        assertEquals("teh ", text());
    }
    @Test public void userSelectionIsNotAppliedToLongerOrNewWord() {
        type(ENGLISH, "teh");
        QwertyInput.Choice old = SoftCommit.qwertyChoice();
        assertTrue(SoftCommit.qwertySelect(old, true));
        type(ENGLISH, "tehran");
        assertFalse(SoftCommit.qwertySelect(old, true));
        space("tehran");
        assertEquals("tehran ", text());
    }
    @Test public void noAutoOnFocusLossChangedFieldOrPlainPaste() {
        mode(Settings.QWERTY_EN, "auto");
        type(ENGLISH, "teh");
        ic.finishComposingText();
        assertEquals("teh", text());
        connection();
        type(ENGLISH, "teh");
        ime.info = normal();
        space("teh");
        assertEquals("teh ", text());
        connection();
        ic.commitText("wrold ", 1);
        assertEquals("wrold ", text());
    }
    @Test public void separateSettingsAndDisableBeforeCommit() {
        mode(Settings.QWERTY_EN, "off");
        type(ENGLISH, "teh");
        assertNull(SoftCommit.qwertyChoice());
        connection();
        type(JAPANESE, "ありがつお");
        assertFalse(SoftCommit.qwertyChoice().selected);
        SoftCommit.qwertySelect(SoftCommit.qwertyChoice(), true);
        mode(Settings.QWERTY_JA, "off");
        space("ありがつお");
        assertEquals("ありがつお\u3000", text());
    }
    @Test public void cursorMovementInvalidatesASelectedCorrection() {
        type(ENGLISH, "wrold");
        assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(), true));
        ic.setSelection(2, 2);
        assertNull(SoftCommit.qwertyChoice());
        ic.finishComposingText();
        assertEquals("wrold", text());
    }

    @Test public void changingOnlyTheEnglishModeDoesNotEnableJapaneseAuto() {
        mode(Settings.QWERTY_EN, "auto");
        type(JAPANESE, "おはよい");
        space("おはよい");
        assertEquals("おはよい\u3000", text());
    }

    @Test public void noSuggestionsInSensitiveFieldsOrWithoutKeyboardTap() {
        for (int v : new int[]{InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE}) {
            ime.info.inputType = InputType.TYPE_CLASS_TEXT | v;
            type(ENGLISH, "wrold");
            assertNull(SoftCommit.qwertyChoice());
        }
        ime.info.inputType = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD;
        assertFalse(QwertyInput.safe(ime.info));
        ime.info = normal();
        ime.info.imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
        type(ENGLISH, "teh");
        assertNull(SoftCommit.qwertyChoice());
        ime.info = normal();
        ic.setComposingText("teh", 1);
        assertNull(SoftCommit.qwertyChoice());
    }

    static final class SoftKeyView extends View {
        SoftKeyView(Activity a, String name) { super(a); setContentDescription(name); }
    }
    private void addKey(String label, int x, int y, int width) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(width, 46);
        lp.leftMargin = x; lp.topMargin = y;
        keys.addView(new SoftKeyView(host, label), lp);
    }
    private void keyboard(boolean japanese, boolean twelve) throws Exception {
        keyboard(japanese,twelve,false);
    }
    private void keyboard(boolean japanese, boolean twelve, boolean numbers) throws Exception {
        host = Robolectric.buildActivity(Activity.class).setup().get();
        keys = new FrameLayout(host);
        String[] rows = twelve ? new String[]{"あかさ", "たなは", "まやら", "わ、。"} :
            new String[]{"qwertyuiop", "asdfghjkl", "zxcvbnm"};
        for (int y = 0; y < rows.length; y++)
            for (int x = 0; x < rows[y].length(); x++)
                addKey(rows[y].substring(x, x+1), x * 39, 500 + y * 48, 38);
        addKey(japanese ? "アルファベット入力キーボード" : "かな入力キーボード", 0, 700, 48);
        addKey("スペース", 100, 700, 160);
        if (numbers) for (int i=0; i<10; i++) addKey(KeyErrors.NUMBERS.substring(i,i+1),39*i,452,38);
        root = SegmentStrip.wrap(ime, keys);
        host.setContentView(root, new ViewGroup.LayoutParams(400,800));
        root.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        root.layout(0,0,400,800);
        assertTrue(root instanceof Glide.Frame);
        InputMethodService.Insets in = new InputMethodService.Insets();
        in.contentTopInsets = 440; in.visibleTopInsets = 440;
        SegmentStrip.fixInsets(ime, in);
    }
    private void key(int x, int y) {
        for (int a : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent ev = MotionEvent.obtain(10, 11+a, a, x, y, 0);
            root.dispatchTouchEvent(ev);
            ev.recycle();
        }
    }
    @Test public void enterOnKanaGridIgnoresModeSwitchAnchors() {
        java.util.List<android.graphics.RectF> cells=new java.util.ArrayList<>();
        java.util.Map<android.graphics.RectF,String> labels=new java.util.IdentityHashMap<>();
        String grid="あかさたなはまやらわ、。";
        for(int i=0;i<grid.length();i++){
            int x=(i%3)*80,y=48*(1+i/3);
            android.graphics.RectF r=new android.graphics.RectF(x,y,x+79,y+47);
            cells.add(r);labels.put(r,grid.substring(i,i+1));
        }
        android.graphics.RectF change=new android.graphics.RectF(0,0,38,46);
        android.graphics.RectF enter=new android.graphics.RectF(240,192,319,239);
        cells.add(change);cells.add(enter);
        for(String mode:new String[]{"かな入力キーボード","アルファベット入力キーボード"}){
            labels.put(change,mode);
            for(String text:new String[]{"改行","確定","送信","検索","enter","next"}){
                labels.put(enter,text);
                FlickBoard hit=FlickBoard.find(cells,labels,278,216);
                assertNotNull(mode+text,hit);
                assertTrue(hit.boundary && !hit.backspace && hit.cell<0);
                assertEquals(JAPANESE,hit.language);
            }
        }
        assertFalse(Glide.enterLabel("空白"));
        assertFalse(Glide.enterLabel("削除"));
        assertFalse(Glide.enterLabel("変換"));
        assertFalse(Glide.enterLabel("送信先"));
    }

    @Test public void realKeyboardFrameChoiceButtonAndCommit() throws Exception {
        keyboard(false, false);
        key(60,520);
        ic.setComposingText("wrold",1);
        ShadowLooper.idleMainLooper();
        QwertyInput.Choice c = SoftCommit.qwertyChoice();
        assertNotNull(c);
        assertFalse(c.selected);
        TextView button = SettingsScreensTest.find(root, "world");
        assertNotNull(button);
        assertTrue(button.isShown());
        assertTrue(button.performClick());
        assertTrue(SoftCommit.qwertyChoice().selected);
        key(140,720);
        ic.finishComposingText();
        ic.commitText(" ",1);
        assertEquals("world ", text());
    }
    @Test public void actualTapOnSuggestionAfterFiveKeys() throws Exception {
        keyboard(false, false);
        String word = "wrold";
        String[] rows = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
        for (int i = 0; i < word.length(); i++) {
            int row = 0;
            while (rows[row].indexOf(word.charAt(i)) < 0) row++;
            key(39 * rows[row].indexOf(word.charAt(i)) + 19, 520 + 48 * row);
            // Simulate the successive compositions sent by the host IME.
            ic.setComposingText(word.substring(0, i + 1), 1);
            ShadowLooper.idleMainLooper(80, java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        ShadowLooper.idleMainLooper(500, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals(word, text());
        root.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        root.layout(0,0,400,800);
        TextView button = SettingsScreensTest.find(root, "world");
        assertNotNull(button);
        int[] at = new int[2], origin = new int[2];
        button.getLocationInWindow(at);
        root.getLocationInWindow(origin);
        int x = at[0] - origin[0] + button.getWidth()/2;
        int y = at[1] - origin[1] + button.getHeight()/2;
        assertTrue(SegmentStrip.onStrip(x, y));
        key(x, y);
        ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertTrue(SoftCommit.qwertyChoice().selected);
        assertEquals(word, text());
        key(140,720);
        ic.commitText(word, 1);
        ic.commitText(" ", 1);
        assertEquals("world ", text());
    }
    @Test public void romajiLayoutSpaceAndNoDoubleInsert() throws Exception {
        keyboard(true, false);
        mode(Settings.QWERTY_JA, "auto");
        key(60,520);
        ic.setComposingText("おはよい",1);
        ShadowLooper.idleMainLooper();
        assertTrue(SoftCommit.qwertyChoice().selected);
        key(140,720);
        ic.commitText("おはよい",1);
        assertEquals("おはよう", text());
    }
    @Test public void twelveKeysDoNotUseRomanCorrectionPreference() throws Exception {
        keyboard(true, true);
        mode(Settings.QWERTY_JA, "auto");
        mode(Settings.FLICK_JA,"off");
        key(60,520);
        ic.setComposingText("おはよい",1);
        finishExtra();
        assertNull(SoftCommit.qwertyChoice());
    }

    private void flickBoard(boolean ja)throws Exception{
        keyboard(true,true);
        keys.removeAllViews();
        String[] labels=ja?new String[]{"あ","か","さ","た","な","は","ま","や","ら","゛゜大⇔小","わ","、。"}:
                new String[]{"@","ABC","DEF","GHI","JKL","MNO","PQRS","TUV","WXYZ","⇧","-","."};
        for(int r=0;r<4;r++){
            addKey("モード",0,500+48*r,78);
            for(int i=0;i<3;i++)addKey(labels[r*3+i],80+i*80,500+r*48,78);
            addKey(new String[]{"削除","→","空白","確定"}[r],320,500+48*r,78);
        }
        root.measure(View.MeasureSpec.makeMeasureSpec(400,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800,View.MeasureSpec.EXACTLY));
        root.layout(0,0,400,800);
    }
    private void flickType(String word)throws Exception{
        for(int j=0;j<word.length();j++){
            char c=word.charAt(j);
            int cell=FlickKeys.key(c),dir=FlickKeys.dir(c);
            float x=119+cell%3*80,y=523+cell/3*48;
            int dx=dir==1?-31:dir==3?31:0,dy=dir==2?-31:dir==4?31:0;
            for(int a:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP}){
                float t=a==MotionEvent.ACTION_DOWN?0:a==MotionEvent.ACTION_MOVE?.6f:1;
                MotionEvent e=MotionEvent.obtain(10,10+(long)(50*t),a,x+t*dx,y+t*dy,0);
                root.dispatchTouchEvent(e);e.recycle();
            }
            if((FlickKeys.code(c)>>7)>0)key(119,667);
            assertTrue(ic.setComposingText(word.substring(0,j+1),1));
        }
        finishExtra();
    }
    private void traceWord(String word,int end)throws Exception{
        ime.active=ic;
        long now=android.os.SystemClock.uptimeMillis(),at=now;
        float px=0,py=0;
        for(int i=0;i<word.length();i++){
            int cell=FlickKeys.key(word.charAt(i));
            float x=119+cell%3*80,y=523+cell/3*48;
            int n=i==0?1:5;
            for(int j=1;j<=n;j++){
                float u=px+(x-px)*j/n,v=py+(y-py)*j/n;
                MotionEvent e=MotionEvent.obtain(now,at+=10,i==0?MotionEvent.ACTION_DOWN:MotionEvent.ACTION_MOVE,u,v,0);
                root.dispatchTouchEvent(e);e.recycle();
            }
            px=x;py=y;
        }
        MotionEvent e=MotionEvent.obtain(now,at+10,end,px,py,0);
        root.dispatchTouchEvent(e);e.recycle();
        finishExtra();
        root.measure(View.MeasureSpec.makeMeasureSpec(400,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800,View.MeasureSpec.EXACTLY));
        root.layout(0,0,400,800);
    }
    private TextView traceButton(String word){
        TextView v=SettingsScreensTest.find(root,word);
        assertNotNull(word,v);
        assertEquals("グライド入力の候補を選択 "+word,v.getContentDescription().toString());
        assertTrue(v.isShown());
        return v;
    }
    @Test public void twelveKeyTraceNeedsOptInAndOneTap()throws Exception{
        flickBoard(true);traceWord("ありがとう",MotionEvent.ACTION_UP);
        assertNull(field(SegmentStrip.class,"pickGlide").get(null));
        mode(Settings.FLICK_TRACE,"true");mode(Settings.FLICK_JA,"off");
        traceWord("ありがとう",MotionEvent.ACTION_UP);
        assertEquals("",text());TextView v=traceButton("ありがとう");
        assertTrue(v.performClick());assertEquals("ありがとう",text());
        v.performClick();assertEquals("ありがとう",text());
    }
    @Test public void twelveKeyTraceEnglishAndRegionalChoices()throws Exception{
        flickBoard(false);mode(Settings.FLICK_TRACE,"true");
        traceWord("world",MotionEvent.ACTION_UP);
        assertEquals("",text());assertTrue(traceButton("world").performClick());assertEquals("world",text());
    }
    @Test public void twelveKeyTrailLearnedReadingsRequireThreeUsesAndPermission()throws Exception{
        dictionarySession();flickBoard(true);mode(Settings.FLICK_TRACE,"true");
        String word="みずたまねこ";
        for(int i=0;i<2;i++)local.update(PersonalLexicon.word(JAPANESE,word,word));
        assertEquals(0,local.index.flick.traceWords(JAPANESE).length);
        local.update(PersonalLexicon.word(JAPANESE,word,word));
        assertArrayEquals(new String[]{word},local.index.flick.traceWords(JAPANESE));
        assertEquals(0,local.index.flick.traceWords(ENGLISH).length);
        for(String option:new String[]{Settings.FLICK_TRACE_PERSONAL,Settings.FLICK_LEARN,Settings.QWERTY_LEARN}){
            connection();mode(option,option.equals(Settings.FLICK_TRACE_PERSONAL)?"false":"off");
            traceWord(word,MotionEvent.ACTION_UP);
            TextView v=SettingsScreensTest.find(root,word);
            assertTrue(option,v==null || !v.isShown());
            mode(option,option.equals(Settings.FLICK_TRACE_PERSONAL)?"true":option.equals(Settings.FLICK_LEARN)?"follow":"learn");
        }
        connection();mode(Settings.FLICK_LEARN,"read");
        traceWord(word,MotionEvent.ACTION_UP);
        assertTrue(traceButton(word).performClick());flushed();
        assertEquals(word,text());assertEquals(1,local.db.words());
        assertEquals(4,local.db.add(PersonalLexicon.word(JAPANESE,word,word)).count);
    }
    @Test public void twelveKeyTrailTapCountsOnceOnlyAfterCommit()throws Exception{
        dictionarySession();flickBoard(true);mode(Settings.FLICK_TRACE,"true");
        traceWord("こんにちは",MotionEvent.ACTION_UP);flushed();assertEquals(0,local.db.words());
        TextView chip=traceButton("こんにちは");
        assertTrue(chip.performClick());chip.performClick();flushed();
        assertEquals("こんにちは",text());assertEquals(1,local.db.words());
        assertEquals(2,local.db.add(PersonalLexicon.word(JAPANESE,"こんにちは","こんにちは")).count);
    }
    @Test public void twelveKeyTraceDoesNotActAfterCancelCursorOrSwitch()throws Exception{
        flickBoard(true);mode(Settings.FLICK_TRACE,"true");
        traceWord("ありがとう",MotionEvent.ACTION_CANCEL);
        assertNull(field(SegmentStrip.class,"pickGlide").get(null));
        traceWord("なまらさむい",MotionEvent.ACTION_UP);
        TextView stale=traceButton("なまらさむい");
        connection();ime.active=ic;stale.performClick();assertEquals("",text());
        traceWord("こんにちは",MotionEvent.ACTION_UP);
        TextView other=traceButton("こんにちは");
        ime.info=normal();other.performClick();assertEquals("",text());
        traceWord("ありがとう",MotionEvent.ACTION_UP);
        TextView off=traceButton("ありがとう");
        mode(Settings.FLICK_TRACE,"false");off.performClick();assertEquals("",text());
    }
    @Test public void twelveKeyTraceShortFlickAndPrivateFieldsPreserved()throws Exception{
        flickBoard(true);mode(Settings.FLICK_TRACE,"true");
        traceWord("あかさ",MotionEvent.ACTION_UP); // straight
        assertNull(field(SegmentStrip.class,"pickGlide").get(null));
        flickType("ありかとう");expectFlick("ありがとう");
        traceWord("ありがとう",MotionEvent.ACTION_UP);
        assertNull(field(SegmentStrip.class,"pickGlide").get(null)); // existing composition
        connection();ime.info.imeOptions|=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
        traceWord("ありがとう",MotionEvent.ACTION_UP);
        assertNull(field(SegmentStrip.class,"pickGlide").get(null));
        ime.info=normal();ime.info.inputType|=InputType.TYPE_TEXT_VARIATION_PASSWORD;
        traceWord("ありがとう",MotionEvent.ACTION_UP);
        assertNull(field(SegmentStrip.class,"pickGlide").get(null));assertEquals("",text());
    }
    private void flickDraft(String word)throws Exception{
        SoftCommit.flickKey(JAPANESE);
        assertTrue(ic.setComposingText(word,1));
        finishExtra();
    }
    private int expectFlick(String word){
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        assertNotNull(word,c);
        for(int i=1;i<c.size();i++)if(word.equals(c.at(i)))return i;
        fail("not offered "+word+" / "+c.replacement+" / "+c.alternative);return -1;
    }
    @Test public void twelveKeyWideABCAndKanaGroupLabels()throws Exception{
        flickBoard(false);
        for(int i=0;i<keys.getChildCount();i++){
            View v=keys.getChildAt(i);
            String s=String.valueOf(v.getContentDescription());
            if(v instanceof android.widget.TextView && s.equals("null"))s=((android.widget.TextView)v).getText().toString();
            if(!s.matches("[A-Z]{3,4}"))continue;
            StringBuilder b=new StringBuilder();
            for(char c:s.toCharArray())b.append((char)(c+0xfee0)).append('　');
            v.setContentDescription(b);
        }
        assertEquals("hello",FlickKeys.normalize("Ｈｅｌｌｏ",false));
        assertEquals("Hello",FlickKeys.casing("Ｈｌｅｌｏ","hello"));
        assertNull(FlickKeys.normalize("ＵＲＬ",false));
        flickType("Hlelo");expectFlick("Hello");
    }

    @Test public void twelveKeyFittedGeometryUsesActualAngleAndNeighbour()throws Exception{
        for(int shape=0;shape<5;shape++){
            FitShape.Key[] a=FitShape.sample(shape);
            FitShape.Key from=a[0],to=a[1];
            assertEquals(-1,FlickEvidence.fittedEdge(a,0,from.x,from.y));
            boolean matched=false;
            for(int i=30;i<=62;i++){
                float x=from.x+(to.x-from.x)*i/100,y=from.y+(to.y-from.y)*i/100;
                if(FitShape.hit(a,x,y)==0 && FlickEvidence.fittedEdge(a,0,x,y)==1)matched=true;
            }
            assertTrue("edge in sample "+shape,matched);
            float dir=Float.isNaN(from.a[1])?FitShape.BASE[1]+from.t:from.a[1];
            int j=FlickEvidence.fittedStroke(0,-1,from,-1,10*(float)Math.cos(Math.toRadians(dir)),
                     10*(float)Math.sin(Math.toRadians(dir)),13);
            assertEquals(4,FlickEvidence.bonus(j,'あ','う'));
            assertEquals(0,FlickEvidence.bonus(j,'あ','い'));
        }
    }
    @Test public void twelveKeyLearningGeneralizesOnlyAfterTwoDistinctWords(){
        FlickHistory h=new FlickHistory();
        for(int i=0;i<5;i++)h.publish(FlickHistory.choice(JAPANESE,"ありかとう","ありがとう"));
        assertTrue(h.snapshot(JAPANESE,5).habits.isEmpty());
        h.publish(FlickHistory.choice(JAPANESE,"かんばって","がんばって"));
        FlickSearch q=new FlickSearch("かっこう",true,null,false,true,null);
        q.personal(h.snapshot(JAPANESE,4));
        assertEquals(2,q.habit("がっこう"));
        h.publish(FlickHistory.choice(JAPANESE,"かんばって",""));
        assertTrue(h.snapshot(JAPANESE,4).habits.isEmpty());
    }
    @Test public void twelveKeyRealFrameCandidateAndManualCommit()throws Exception{
        flickBoard(true);mode(Settings.QWERTY_JA,"off");
        flickType("ありかとう");
        assertEquals("ありかとう",text());
        assertEquals(1,expectFlick("ありがとう"));
        TextView chip=SettingsScreensTest.find(root,"ありがとう");
        assertNotNull(chip);assertTrue(chip.isShown());assertTrue(chip.performClick());
        key(359,667);assertTrue(ic.commitText("ありかとう",1));
        assertEquals("ありがとう",text());
    }
    @Test public void twelveKeyDirectionAndUnpickedText()throws Exception{
        flickBoard(true);flickType("おはよい");
        expectFlick("おはよう");
        key(359,619);ic.commitText("おはよい",1);
        assertEquals("おはよい",text());
    }
    @Test public void twelveKeyLatinPageAndCase()throws Exception{
        flickBoard(false);mode(Settings.QWERTY_EN,"off");
        flickType("Hlelo");expectFlick("Hello");
        assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),1));
        key(359,667);ic.commitText("Hlelo",1);assertEquals("Hello",text());
    }
    @Test public void twelveKeyFlickCorrectionsAcrossErrorFamilies()throws Exception{
        mode(Settings.FLICK_SIZE,"deep");
        for(String pair:new String[]{"がつこう がっこう","かんぱって がんばって","ぱそごん ぱそこん",
                "すみまぜん すみません","こにんちは こんにちは","こんいちは こんにちは",
                "こんんにちは こんにちは","ぎゆうにゅう ぎゅうにゅう","だいしようぶ だいじょうぶ",
                "せんたもぬ せんたくもの","しんかんん しんかんせん","ありかとあ ありがとう"}){
            String[] p=pair.split(" ");
            flickDraft(p[0]);expectFlick(p[1]);
            assertFalse(SoftCommit.qwertyChoice().selected);
        }
    }
    @Test public void twelveKeyCorrectWordsAndCounterSafety()throws Exception{
        mode(Settings.FLICK_JA,"auto");
        for(String sample:new String[]{"ありがとう","こんにちは","びよういん","おおきに","なまらさむい",
                "なんくるないさー","りんご５こ","だい3しょう","Pixel10Pro","OAuth2","あいう@example.org"}){
            flickDraft(sample);assertNull(sample,SoftCommit.qwertyChoice());
        }
    }
    @Test public void twelveKeyNumbersOptionalManualOnly()throws Exception{
        mode(Settings.FLICK_JA,"auto");mode(Settings.QWERTY_NUMBERS,"false");
        for(String sample:new String[]{"ありが5う","ありが４う"}){
            flickDraft(sample);expectFlick("ありがとう");assertFalse(SoftCommit.qwertyChoice().selected);
        }
        mode(Settings.FLICK_NUMBERS,"false");flickDraft("ありが5う");assertNull(SoftCommit.qwertyChoice());
    }
    @Test public void twelveKeyRegionalWordsAndSwitch()throws Exception{
        mode(Settings.FLICK_JA,"auto");mode(Settings.QWERTY_DIALECT,"off");
        for(String pair:new String[]{"なまらさむお なまらさむい","なんてやねん なんでやねん","なんくるないざ なんくるないさ"}){
            String[] p=pair.split(" ");flickDraft(p[0]);expectFlick(p[1]);assertFalse(SoftCommit.qwertyChoice().selected);
        }
        mode(Settings.FLICK_DIALECT,"off");flickDraft("なまらさむお");
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        if(c!=null)for(int i=1;i<c.size();i++)assertNotEquals("なまらさむい",c.at(i));
    }
    @Test public void twelveKeyKeepsConvertedPrefix()throws Exception{
        mode(Settings.FLICK_JA,"auto");
        String draft="今日もせんたくもぬ";
        SoftCommit.flickKey(JAPANESE);ic.setComposingText(draft,1);
        SoftCommit.qwertySegments(draft,"きょうもせんたくもぬ",java.util.Arrays.asList(
              new String[]{"今日も","きょうも"},new String[]{"せんたくもぬ","せんたくもぬ"}),false);
        finishExtra();int pick=expectFlick("今日もせんたくもの");
        assertFalse(SoftCommit.qwertyChoice().selected);assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),pick));
        ic.commitText(draft,1);assertEquals("今日もせんたくもの",text());
    }
    @Test public void twelveKeyAutoOnlyAtBoundaryAndCanVeto()throws Exception{
        mode(Settings.FLICK_JA,"auto");flickBoard(true);
        flickType("こにんちは");assertTrue(SoftCommit.qwertyChoice().selected);assertEquals("こにんちは",text());
        key(359,667);ic.commitText("こにんちは",1);assertEquals("こんにちは",text());
        connection();flickType("こにんちは");
        assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),0));
        key(359,667);ic.commitText("こにんちは",1);assertEquals("こにんちは",text());
    }
    @Test public void twelveKeyProductiveEndingsAreManualEvenAfterLearning()throws Exception{
        dictionarySession();mode(Settings.FLICK_JA,"auto");mode(Settings.FLICK_SIZE,"deep");
        String raw="たすかるけむ",fixed="たすかるけん";
        for(int i=0;i<3;i++){
            connection();flickDraft(raw);
            int pick=expectFlick(fixed);
            assertFalse(SoftCommit.qwertyChoice().selected);
            if(i==2)break;
            assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),pick));
            space(raw);flushed();assertEquals(fixed+"　",text());
        }
        assertEquals(2,local.index.flick.decision(raw).count);
        space(raw);assertEquals(raw+"　",text());flushed();
        connection();flickDraft(fixed);assertNull(SoftCommit.qwertyChoice());
        connection();mode(Settings.FLICK_DIALECT,"off");flickDraft(raw);
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        if(c!=null)for(int i=1;i<c.size();i++)assertNotEquals(fixed,c.at(i));
    }
    @Test public void twelveKeyAdditionalRegionalEndingsSurviveActualComposition()throws Exception{
        mode(Settings.FLICK_JA,"auto");mode(Settings.FLICK_SIZE,"deep");
        for(String pair:new String[]{"たすかるもんぜ たすかるもんで","はたらくばあ はたらくばい",
                "せんせいやけむ せんせいやけん","ぎんこうやいひーん ぎんこうやいびーん"}){
            String[] p=pair.split(" ");
            connection();flickDraft(p[0]);int slot=expectFlick(p[1]);
            assertFalse(SoftCommit.qwertyChoice().selected);assertEquals(p[0],text());
            assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),slot));
            space(p[0]);assertEquals(p[1]+"　",text());
            connection();flickDraft(p[1]);assertNull(SoftCommit.qwertyChoice());
        }
    }
    @Test public void twelveKeyCorrectionLearnsTwiceAndDoesNotTrainRomanSlips()throws Exception{
        dictionarySession();mode(Settings.FLICK_JA,"auto");
        for(int n=0;n<2;n++){
            connection();flickDraft("ありかとう");int pick=expectFlick("ありがとう");
            assertFalse(SoftCommit.qwertyChoice().selected);assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),pick));
            space("ありかとう");flushed();
        }
        dictionarySession();connection();flickDraft("ありかとう");assertTrue(SoftCommit.qwertyChoice().selected);
        space("ありかとう");flushed();assertEquals("ありがとう　",text());
        assertEquals(2,local.index.flick.decision("ありかとう").count);
        assertFalse(local.index.decided(JAPANESE,PersonalLexicon.trigger(JAPANESE,"ありかとう")));
        connection();flickDraft("ありかとう");
        assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),0));space("ありかとう");flushed();
        connection();flickDraft("ありかとう");assertFalse(SoftCommit.qwertyChoice().selected);
    }
    @Test public void twelveKeyOlderPreferenceCanOnlyAddAChipToTheSameDraft()throws Exception{
        dictionarySession();mode(Settings.FLICK_JA,"auto");
        String raw="みずたまねき",goal="みずたまねこ";
        for(int i=0;i<2;i++)local.update(FlickHistory.choice(JAPANESE,raw,goal));
        for(int i=0;i<6;i++)local.update(PersonalLexicon.word(ENGLISH,"synthetic","synthetic"));
        local.index=local.db.load(1);assertTrue(local.archived());assertNull(local.index.flick.decision(raw));
        connection();flickDraft(raw);flushed();ShadowLooper.idleMainLooper();
        expectFlick(goal);assertFalse(SoftCommit.qwertyChoice().selected);
        connection();SoftCommit.flickKey(JAPANESE);ic.setComposingText(raw,1);
        connection();flushed();finishExtra();assertNull(SoftCommit.qwertyChoice());
        mode(Settings.FLICK_LEARN,"off");flickDraft(raw);flushed();ShadowLooper.idleMainLooper();
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        if(c!=null)for(int i=1;i<c.size();i++)assertNotEquals(goal,c.at(i));
    }
    @Test public void twelveKeyHabitNeedsDistinctWordsAndRespectsRejection(){
        FlickHistory h=new FlickHistory();
        h.publish(FlickHistory.choice(JAPANESE,"まちあわぜ","まちあわせ"));
        h.publish(FlickHistory.choice(JAPANESE,"まちあわぜ","まちあわせ"));
        assertTrue(h.snapshot(JAPANESE,5).habits.isEmpty());
        h.publish(FlickHistory.choice(JAPANESE,"しあわぜ","しあわせ"));
        assertEquals(Integer.valueOf(2),h.snapshot(JAPANESE,5).habits.get("ぜ|せ"));
        h.publish(FlickHistory.choice(JAPANESE,"まちあわぜ",""));
        assertTrue(h.snapshot(JAPANESE,5).habits.isEmpty());
    }
    @Test public void twelveKeyPrivateFieldsDoNotReadOrLearn()throws Exception{
        dictionarySession();
        for(int variation:new int[]{InputType.TYPE_TEXT_VARIATION_PASSWORD,InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                InputType.TYPE_TEXT_VARIATION_URI,InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,0}){
            ime.info=normal();ime.info.inputType|=variation;
            if(variation==0)ime.info.imeOptions|=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
            connection();flickDraft("ありかとう");assertNull(SoftCommit.qwertyChoice());
            space("ありかとう");flushed();
        }
        assertEquals(0,local.db.words()+local.db.choices());
    }
    @Test public void twelveKeyLearningUsesGlobalAndLocalOptOuts()throws Exception{
        dictionarySession();
        for(String pref:new String[]{"read","off"}){
            mode(Settings.FLICK_LEARN,pref);flickDraft("みずたまねこ");space("みずたまねこ");flushed();
            assertEquals(0,local.db.words());
        }
        mode(Settings.FLICK_LEARN,"follow");mode(Settings.QWERTY_LEARN,"off");
        flickDraft("みずたまねこ");space("みずたまねこ");flushed();assertEquals(0,local.db.words());
        mode(Settings.QWERTY_LEARN,"learn");flickDraft("みずたまねこ");space("みずたまねこ");flushed();
        assertTrue(local.index.flick.exact("みずたまねこ"));
        mode(Settings.FLICK_LEARN,"read");flickDraft("みずたまねき");expectFlick("みずたまねこ");
    }
    @Test public void twelveKeyDelayedCandidatesNeverReviveAnotherEditor()throws Exception{
        for(int cause=0;cause<5;cause++){
            ime.info=normal();connection();
            mode(Settings.FLICK_JA,"suggest");
            SoftCommit.flickKey(JAPANESE);ic.setComposingText("ありかとう",1);
            if(cause==0)ime.info=normal();
            if(cause==1)connection();
            if(cause==2)mode(Settings.FLICK_JA,"off");
            if(cause==3)ic.commitText("ありかとう",1);
            if(cause==4){SoftCommit.flickKey(JAPANESE);ic.setComposingText("ありがとう",1);}
            finishExtra();assertNull("cause "+cause,SoftCommit.qwertyChoice());
        }
    }

    // The touch actually has to land on a child of Glide.Frame. Only the host's
    // composition callback is simulated here, including the kana for o-h-a-y-o-u.
    private void compareEdge(boolean japanese, int offset, boolean suggest, String lastKey,
                             String beforeCommit, String offer, String afterCommit) throws Exception {
        keyboard(japanese, false);
        mode(japanese ? Settings.QWERTY_JA : Settings.QWERTY_EN, suggest ? "suggest" : "auto");
        StringBuilder taps = new StringBuilder();
        String prefix = japanese ? "ohayo" : "hell";
        String[] partials = {"お", "おh", "おは", "おはy", "おはよ"};
        for (int index = 0; index < keys.getChildCount(); index++) {
            View v = keys.getChildAt(index);
            String label = v.getContentDescription().toString();
            if (label.length() != 1) continue;
            v.setOnClickListener(clicked -> {
                taps.append(label);
                String draft = taps.toString();
                if (japanese) {
                    if (taps.length() <= partials.length) draft = partials[taps.length() - 1];
                    else if (draft.equals("ohayou")) draft = "おはよう";
                    else if (draft.equals("ohayoi")) draft = "おはよい";
                    else fail("unexpected key target " + draft);
                }
                assertTrue(ic.setComposingText(draft, 1));
            });
        }
        for (int i = 0; i < prefix.length(); i++) {
            int slot = "qwertyuiopasdfghjklzxcvbnm".indexOf(prefix.charAt(i));
            View v = keys.getChildAt(slot);
            key(v.getLeft() + v.getWidth() / 2, v.getTop() + v.getHeight() / 2);
            ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        assertEquals(prefix, taps.toString());
        View target = keys.getChildAt("qwertyuiop".indexOf(japanese ? 'u' : 'o'));
        key(target.getLeft() + offset, target.getTop() + target.getHeight() / 2);
        ShadowLooper.idleMainLooper(200, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals(prefix + lastKey, taps.toString());
        assertEquals(beforeCommit, text());
        QwertyInput.Choice c = SoftCommit.qwertyChoice();
        View bar = (View) field(SegmentStrip.class, "correctionRow").get(null);
        if (offer == null) {
            assertNull(c);
            assertFalse(bar.isShown());
        } else {
            assertEquals(offer, c.replacement);
            assertEquals(!suggest, c.selected);
            assertTrue(bar.isShown());
            assertTrue(SettingsScreensTest.find(bar, beforeCommit).isShown());
            assertTrue(SettingsScreensTest.find(bar, offer).isShown());
            assertEquals(beforeCommit, text());
        }
        key(140,720);
        ic.commitText(beforeCommit, 1);
        ic.commitText(" ", 1);
        ShadowLooper.idleMainLooper(200, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals(afterCommit, text());
        assertFalse(bar.isShown());
        assertNull(SoftCommit.qwertyChoice());
    }

    // Width 38, pitch 39: x=37 is the last pixel of O, x=39 the first of P.
    @Test public void englishCenter() throws Exception {
        compareEdge(false, 19, false, "o", "hello", null, "hello ");
    }
    @Test public void englishInsideRightEdge() throws Exception {
        compareEdge(false, 37, false, "o", "hello", null, "hello ");
    }
    @Test public void englishJustAcrossEdge() throws Exception {
        compareEdge(false, 39, false, "p", "hellp", "hello", "hello ");
    }
    @Test public void englishNeighborCenterSameCorrection() throws Exception {
        compareEdge(false, 58, false, "p", "hellp", "hello", "hello ");
    }
    @Test public void englishEdgeSuggestionDoesNotReplace() throws Exception {
        compareEdge(false, 39, true, "p", "hellp", "hello", "hellp ");
    }
    @Test public void japaneseCenter() throws Exception {
        compareEdge(true, 19, false, "u", "おはよう", null, "おはよう\u3000");
    }
    @Test public void japaneseInsideRightEdge() throws Exception {
        compareEdge(true, 37, false, "u", "おはよう", null, "おはよう\u3000");
    }
    @Test public void japaneseJustAcrossEdge() throws Exception {
        compareEdge(true, 39, false, "i", "おはよい", "おはよう", "おはよう\u3000");
    }
    @Test public void japaneseEdgeSuggestionDoesNotReplace() throws Exception {
        compareEdge(true, 39, true, "i", "おはよい", "おはよう", "おはよい\u3000");
    }

    private static String japaneseDraft(String raw, boolean fragment) {
        RomajiDetector r = new RomajiDetector();
        if (fragment) {
            // Key labels in these fixtures are capitalised. Kana mode emits lowercase
            // letters for an incomplete syllable, including one in the middle of a word.
            RomajiDetector.TokenizedInput input = r.tokenize(raw.toLowerCase(Locale.ROOT), false);
            StringBuilder b = new StringBuilder();
            for (RomajiDetector.CompositionUnit item : input.units) b.append(item.kana);
            return b.append(input.pending.toLowerCase(Locale.ROOT)).toString();
        }
        RomajiDetector.RomajiAnalysis a = r.analyze(raw.toLowerCase(Locale.ROOT));
        assertTrue("valid kana in fixture", a.isValid);
        return a.kana + a.partial;
    }

    // Uppercase in a test case specifies key labels. Only kana-mode compositions
    // are supplied by the synthetic host, never a copy of the test's raw key string.
    private String japaneseTaps(String labels, boolean fragment) throws Exception {
        StringBuilder typed = new StringBuilder();
        for (int i = 0; i < 26; ++i) {
            View v = keys.getChildAt(i);
            v.setOnClickListener(k -> {
                typed.append(k.getContentDescription().toString().toUpperCase(Locale.ROOT));
                assertTrue(ic.setComposingText(japaneseDraft(typed.toString(), fragment), 1));
            });
        }
        for (char c : labels.toCharArray()) {
            View v = keys.getChildAt("QWERTYUIOPASDFGHJKLZXCVBNM".indexOf(c));
            key(v.getLeft() + v.getWidth()/2, v.getTop() + v.getHeight()/2);
            ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        assertEquals(labels, typed.toString());
        assertEquals(japaneseDraft(labels, fragment), text());
        return text();
    }

    private String edgeTaps(boolean japanese,String keysIn,String directions) {
        StringBuilder typed=new StringBuilder();
        assertEquals(keysIn.length(),directions.length());
        for(int i=0;i<26;i++) keys.getChildAt(i).setOnClickListener(k -> {
            typed.append(k.getContentDescription().toString());
            assertTrue(ic.setComposingText(japanese ? japaneseDraft(typed.toString(),true) : typed.toString(),1));
        });
        for(int i=0;i<keysIn.length();i++) {
            View v=keys.getChildAt("qwertyuiopasdfghjklzxcvbnm".indexOf(keysIn.charAt(i)));
            int edge=directions.charAt(i)=='<' ? 1 : directions.charAt(i)=='>' ? v.getWidth()-2 : v.getWidth()/2;
            key(v.getLeft()+edge,v.getTop()+v.getHeight()/2);
            ShadowLooper.idleMainLooper(65,java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        assertEquals(keysIn,typed.toString());
        return text();
    }

    @Test public void edgeIsEvidenceOnlyAndOriginalCommitsInAuto() throws Exception {
        keyboard(false,false);
        mode(Settings.QWERTY_EN,"auto");
        String shown=edgeTaps(false,"sest","..<.");
        assertEquals("sest",shown);
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        assertNotNull(c);
        assertEquals("seat",c.replacement);
        assertFalse(c.selected);
        key(140,720);
        ic.commitText(shown,1);
        assertEquals("sest",text());
        assertNull(SoftCommit.qwertyChoice());
    }

    @Test public void middleAndDisabledEdgeDoNotResolveAnAmbiguousTap() throws Exception {
        keyboard(false,false);
        assertEquals("sest",edgeTaps(false,"sest","...."));
        assertNull(SoftCommit.qwertyChoice());
        SoftCommit.qwertyKey(null,false);
        connection();
        Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_TOUCH,false).commit();
        assertEquals("sest",edgeTaps(false,"sest","..<."));
        assertNull(SoftCommit.qwertyChoice());
    }

    @Test public void typingWithTwoEdgesInRomajiDisplaysTapOnlyChoice() throws Exception {
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"auto");
        String shown=edgeTaps(true,"gesohesi","....<..>");
        assertEquals("げそへし",shown);
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        assertNotNull(c);
        assertEquals("げそげそ",c.replacement);
        assertFalse(c.selected);
        tapVisibleForm("げそげそ");
        assertEquals(shown,text());
        finishJapanese(shown,"げそげそ");
    }

    @Test public void missingKeyAndEdgeUseTheSameOfferedWordAsTheChip() throws Exception {
        keyboard(true,false);
        String shown=edgeTaps(true,"otoarihiiku",".......>...");
        assertEquals("おとありひいく",shown);
        assertNotNull(SoftCommit.qwertyChoice());
        tapVisibleForm("おとまりほいく");
        finishJapanese(shown,"おとまりほいく");
    }

    @Test public void edgeWithAdditionalMistakesUsesManualSlotOnly() throws Exception {
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"auto");
        mode(Settings.QWERTY_DEEP,"off");
        for (String[] row:new String[][]{{"htiikumei","...>.....","ひとくめい"},
                {"aukitonn",">.......","すいとん"},{"goouritsukonn",">............","ほうりつこん"},
                {"sjimoyashili",".<........<.","しもやしき"},
                {"aodaleito","....<..<.","あおだけいろ"},
                {"anganaki","....>...","ながまき"}}) {
            connection();
            String shown=edgeTaps(true,row[0],row[1]);
            finishExtra();
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            assertNotNull(shown,c);
            assertFalse(c.selected);
            assertTrue(shown+" -> "+c.replacement+" "+c.alternative,
                    row[2].equals(c.replacement) || row[2].equals(c.alternative));
            if (row[0].equals("anganaki")) {
                assertEquals("ながなき",c.replacement);
                assertEquals(row[2],c.alternative);
            }
            assertEquals(shown,text());
            if (row[0].equals("goouritsukonn")) finishJapanese(shown,shown);
            else {
                tapVisibleForm(row[2]);
                assertEquals(shown,text());
                finishJapanese(shown,row[2]);
            }
        }
    }

    @Test public void recoverAlternativeSpellingFromCentresWithoutAutoCommit() throws Exception {
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"auto");
        mode(Settings.QWERTY_DEEP,"off");
        for(String[] row:new String[][]{{"kentiusagyou","けんとうさぎょう"},
                {"awadaci","あわだち"},{"monomrsi","ものもらい"},{"gyolasu","ぎょかす"},
                {"shirabedsu","しらべだす"},{"miqtsukeru","みをつける"},{"loyekitsi","こてきたい"}}) {
            connection();
            String shown=edgeTaps(true,row[0],"......................".substring(0,row[0].length()));
            finishExtra();
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            assertNotNull(row[0]+" "+shown,c);
            assertFalse(c.selected);
            assertTrue(row[0]+" "+c.replacement+"/"+c.alternative,
                    row[1].equals(c.replacement) || row[1].equals(c.alternative));
            assertEquals(shown,text());
            if (row[0].equals("gyolasu")) finishJapanese(shown,shown);
            else {
                tapVisibleForm(row[1]);
                assertEquals(shown,text());
                finishJapanese(shown,row[1]);
            }
        }
    }

    @Test public void aliasOnlyFromMatchingUnfinishedComposition() throws Exception {
        String keys="kentiusagyou";
        TouchEvidence taps=new TouchEvidence();
        for(char c:keys.toCharArray()) taps.tap(c,(char)0);
        TouchEvidence copy=taps.snapshot();
        assertNull(taps.edges());
        taps.reset();
        assertNull(taps.snapshot());
        assertTrue(copy.compatible(keys));
        String text=japaneseDraft(keys,true),normal=RomajiDetector.lettersForReading(text,false);
        TouchModel model=new TouchModel();
        assertEquals(keys,model.spelling(text,copy,normal));
        assertNull(model.spelling(text+"は",copy,normal));
        assertNull(model.spelling(text,copy,keys));
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"auto");
        for(String pref:new String[]{Settings.QWERTY_TOUCH,Settings.QWERTY_NET,Settings.QWERTY_STRONG,Settings.QWERTY_LITE}) {
            connection();
            boolean lite=Settings.QWERTY_LITE.equals(pref);
            Settings.prefs(ime).edit().putBoolean(pref,lite).commit();
            String shown=edgeTaps(true,keys,"............");
            finishExtra();
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            if (lite) {
                // The 96-wide student also consumes matching key spellings.
                assertNotNull(c);
                assertFalse(c.selected);
                assertTrue("けんとうさぎょう".equals(c.replacement) || "けんとうさぎょう".equals(c.alternative));
            } else {
                assertTrue(pref,c==null || !"けんとうさぎょう".equals(c.replacement) && !"けんとうさぎょう".equals(c.alternative));
            }
            finishJapanese(shown,shown);
            Settings.prefs(ime).edit().putBoolean(pref,!lite).commit();
        }
    }

    @Test public void doubleConsonantsAndRareSpellingsAreReplayedExactly() {
        TouchModel engine=new TouchModel();
        for(String keys:new String[]{"tchitousgi","kyouikulai","buyuuxetsurinn","seiyiujakyanagi",
                "hatsunsi","kkkadokusenb","sekkkendai","tsuuitu","senwuku"}) {
            String typed=japaneseDraft(keys,true);
            String canonical=RomajiDetector.lettersForReading(typed,false);
            TouchEvidence t=new TouchEvidence();
            for(char ch:keys.toCharArray())t.tap(ch,(char)0);
            TouchEvidence saved=t.snapshot();
            t.reset();
            assertTrue(saved.compatible(keys));
            assertEquals(keys,keys,engine.spelling(typed,saved,canonical));
            assertNull(engine.spelling(typed+"を",saved,canonical));
            assertNull(t.snapshot());
        }
    }

    @Test public void extraSlotAndActualAliasesUseManualCommit() throws Exception {
        Field weights=field(QwertyInput.class,"large");
        Object prior=weights.get(null);
        try {
            weights.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            keyboard(true,false);
            mode(Settings.QWERTY_JA,"auto");
            mode(Settings.QWERTY_DEEP,"on");
            mode(Settings.QWERTY_LEARN,"off");
            for(String[] pair:new String[][]{{"kyouikulai","きょういくかい"},
                {"sireyue","それゆえ"},
                {"ahygawari","はやがわり"},
                {"sakikiri","さきおくり"},
                {"kanewoorosu","おかねをおろす"},
                {"biushi","びようし"},
                {"myuuminn","にゅうみん"},
                {"minammiki","みなみむき"},
                {"tchitousgi","とちとうし"},
                {"koluritsudaiaku","こくりつだいがく"},
                {"hihashiihonn","ひがしにほん"},
                {"zaweki","ざわめき"},
                {"kinkbu","きんかぶ"}}) {
                for(boolean choose:new boolean[]{false,true})habitTrial(pair[0],pair[1],true,choose);
            }
            mode(Settings.QWERTY_DIALECT,RegionalJapanese.OFF);
            habitTrial("hihashiihonn","ひがしにほん",true,true);
        } finally { weights.set(null,prior); }
    }

    @Test public void aliasRequiresRoundTripAndCompetingEdgesAreBounded() {
        TouchModel engine=new TouchModel();
        for (String[] pair:new String[][]{{"jihushou","..b....."},{"kaikluba","....o..."},
                {"sjimoyashili",".h........k."},{"aodaleito","....k..r."}}) {
            TouchEvidence taps=new TouchEvidence();
            for(int i=0;i<pair[0].length();i++) {
                char next=pair[1].charAt(i);
                taps.tap(pair[0].charAt(i),next=='.'?(char)0:next);
            }
            String text=japaneseDraft(pair[0],true);
            String a=RomajiDetector.lettersForReading(text,false);
            String b=RomajiDetector.lettersForReading(text,true);
            assertEquals(pair[0],engine.align(text,taps,a,b));
            assertNull(engine.align(text+"ね",taps,a,b));
            assertNull(engine.align("メール@example.org",taps,a,b));
        }
        TouchEvidence competing=new TouchEvidence();
        for(char c:"aaaaa".toCharArray()) competing.tap(c,'s');
        assertTrue(competing.incomplete());
        assertNull(competing.edges());
        competing.reset();
        competing.tap('a','s');
        assertFalse(competing.incomplete());
        assertNotNull(competing.edges());
    }

    @Test public void delayedEdgeDoesNotCrossSettingsOrMoveToAnotherWord() throws Exception {
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"auto");
        mode(Settings.QWERTY_DEEP,"off");
        for(int test=0;test<5;test++) {
            Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_TOUCH,test!=1)
                    .putBoolean(Settings.QWERTY_LITE,test==2).commit();
            connection();
            String shown=edgeTaps(true,"htiikumei",test==0 ? "........." : "...>.....");
            if(test==3) Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_TOUCH,false).commit();
            if(test==4) Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_LITE,true).commit();
            finishExtra();
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            if (test==0 || test==2) {
                // The centre path now recognises ti even though the IME's
                // ordinary reverse mapping spells ち as chi. No edge is needed.
                assertNotNull(c);
                assertFalse(c.selected);
                assertTrue("ひとくめい".equals(c.replacement) || "ひとくめい".equals(c.alternative));
            } else if (c!=null) {
                assertFalse("case "+test,c.selected);
                assertNotEquals("case "+test,"ひとくめい",c.replacement);
                assertNotEquals("ひとくめい",c.alternative);
            }
            finishJapanese(shown,shown);
        }
        Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_TOUCH,true).putBoolean(Settings.QWERTY_LITE,false).commit();
        connection();
        String onCenter=edgeTaps(true,"aukitonn","........");
        finishExtra();
        QwertyInput.Choice centered=SoftCommit.qwertyChoice();
        if (centered!=null) {
            assertNotEquals("すいとん",centered.replacement);
            assertNotEquals("すいとん",centered.alternative);
        }
        finishJapanese(onCenter,onCenter);
        TouchEvidence hints=new TouchEvidence();
        String in="htiikumei";
        for (int i=0;i<in.length();i++) hints.tap(in.charAt(i),i==3?'o':(char)0);
        TouchEvidence snapshot=hints.edges();
        hints.reset();
        assertTrue(snapshot.matches(in));
        assertFalse(hints.matches(in));
        assertFalse(snapshot.matches("htipkumei"));
        assertNull(model.finishTouches("りんご5こ",null,snapshot,"all",null));
        assertNull(model.finishTouches("hちいくめい",null,snapshot,"all",()->true));
    }

    @Test public void touchDoesNotCrossFieldsAndNeverHandlesPrivateText() {
        QwertyInput q=new QwertyInput();
        for(int n=0;n<3;n++) {
            ime.info=normal();
            if (n==1) ime.info.inputType|=InputType.TYPE_TEXT_VARIATION_PASSWORD;
            if (n==2) ime.info.imeOptions=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
            for(int i=0;i<4;i++) {
                if (i==3 && n==0) ime.info=normal();
                q.key(ime,ENGLISH,false,"sest".charAt(i),i==2 ? 'a' : (char)0);
                String shown="sest".substring(0,i+1);
                q.compose(ime,shown,shown,false);
            }
            assertNull(q.choice());
        }
        assertFalse(model.suggest(ENGLISH,"esnt").confident);
    }

    private void finishJapanese(String input, String expected) {
        key(140,720);
        ic.commitText(input, 1);
        ShadowLooper.idleMainLooper(150, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals(expected, text());
        assertNull(SoftCommit.qwertyChoice());
    }

    private void tapVisibleForm(String value) throws Exception {
        tapVisibleForm(value,value);
    }

    private void tapVisibleForm(String label,String value) throws Exception {
        tapVisibleForm(label,value,400);
    }

    private void tapVisibleForm(String label,String value,int width) throws Exception {
        pressVisibleForm(label,value,width);
        QwertyInput.Choice choice = SoftCommit.qwertyChoice();
        assertTrue(choice.explicit);
        assertEquals(value, choice.at(choice.index));
    }

    private void pressVisibleForm(String label,String value,int width) throws Exception {
        ShadowLooper.idleMainLooper(350, java.util.concurrent.TimeUnit.MILLISECONDS);
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        root.layout(0,0,width,800);
        View bar = (View) field(SegmentStrip.class, "correctionRow").get(null);
        TextView v = SettingsScreensTest.find(bar, label);
        assertNotNull(v);
        assertTrue(v.getContentDescription().toString().endsWith(value));
        assertTrue(v.isShown());
        assertTrue(v.getWidth() > 0);
        int[] target = new int[2], origin = new int[2];
        v.getLocationInWindow(target);
        root.getLocationInWindow(origin);
        int x = target[0] - origin[0] + v.getWidth()/2;
        int y = target[1] - origin[1] + v.getHeight()/2;
        assertTrue(SegmentStrip.onStrip(x,y));
        key(x,y);
        ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    @Test public void correctedReadingsRespectSegmentBoundariesAndRejectStaleDrafts() {
        QwertyInput.Choice word=new QwertyInput.Choice("私は帰化犬","私はきかい",null,null,1,true,null,2);
        String old="私は\tわたしは\t0\n帰化\tきか\t0\n犬\tいぬ\t0\n";
        CorrectionReading r=CorrectionReading.plan(word,"わたしはきかいぬ",SegmentStrip.parseSegments(old));
        assertNotNull(r);
        assertEquals(1,r.index);
        assertEquals("K\tわたしは\t私は\nK\tきかいぬ\t帰化犬\n",r.merge);
        assertFalse(r.grouped(SegmentStrip.parseSegments(old)));
        assertTrue(r.grouped(SegmentStrip.parseSegments("私は\tわたしは\n帰化犬\tきかいぬ")));
        assertEquals("A\tきかい",r.restore);
        assertEquals(1,r.focus(SegmentStrip.parseSegments("私は\tわたしは\n機会\tきかい"),"私は機会"));
        assertEquals(-1,r.focus(SegmentStrip.parseSegments("私は\tわたしは\n機会\tきかい"),"私は帰化犬"));
        assertTrue(r.confirms("私は機械","私は\tわたしは\n機械\tきかい\n"));
        assertFalse(r.confirms("私は機械","私は\tわたしは\n機械\tきかう\n"));
        assertFalse(r.confirms("私は機械","私は\tわたしは\n機械\tきかい\njunk"));
        assertFalse(r.confirms("私は機会","私は\tわたしは\n機械\tきかい\n"));
        assertNull(CorrectionReading.plan(word,"わたしはきかい",SegmentStrip.parseSegments(old)));
        assertNull(CorrectionReading.plan(word,"わたしはきかいぬ",SegmentStrip.parseSegments(old.replace("0","1"))));
        for(String bad:new String[]{"機械","kikai","き\nかい","き\tかい","きかう"}) {
            QwertyInput.Choice c=new QwertyInput.Choice("聞かう",bad,null,1,true);
            assertNull(CorrectionReading.plan(c,"きかう",SegmentStrip.parseSegments("聞かう\tきかう")));
        }
        for (QwertyInput.Choice c:new QwertyInput.Choice[]{
                new QwertyInput.Choice("きかう","きかい",null,0,true),
                new QwertyInput.Choice("きかう","きかい",null,1,false)})
            assertNull(CorrectionReading.plan(c,"きかう",SegmentStrip.parseSegments("きかう\tきかう")));
    }

    // The native library is arm64-only. Echo its three MOVE_CURSOR replies through
    // the actual InputConnection, including the temporary empty preedit.
    @org.robolectric.annotation.Implements(value=MozkeyBridge.class,isInAndroidSdk=false)
    public static class ReadingEngine {
        static int section=-1, focus=-1;
        static String restore;
        static boolean aside;
        @org.robolectric.annotation.Implementation public static boolean isBound(){return true;}
        @org.robolectric.annotation.Implementation public static boolean requestStash(int i){
            section=i;
            return true;
        }
        @org.robolectric.annotation.Implementation public static boolean stashed(){return aside;}
        @org.robolectric.annotation.Implementation public static void requestRestore(String s){
            restore=s;
            if (s==null) aside=false;
        }
        @org.robolectric.annotation.Implementation public static void requestFocus(int i){focus=i;}
        @org.robolectric.annotation.Implementation public static String takeCommitSegments(){return "機械\tきかい\n";}
    }

    private void offerReading() throws Exception {
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"suggest");
        mode(Settings.QWERTY_PAUSE,"650");
        mode(Settings.QWERTY_LEARN,"off");
        MozkeyBridge.testSegments="きかう\tきかう\t0\n";
        SoftCommit.qwertyKey(JAPANESE,false,'u',(char)0);
        assertTrue(ic.setComposingText("きかう",1));
        SoftCommit.stockOption("きかう","kikau\tきかい");
        assertNotNull(SoftCommit.qwertyChoice());
        ReadingEngine.section=ReadingEngine.focus=-1;
        ReadingEngine.restore=null;
        ReadingEngine.aside=false;
    }

    @Test @org.robolectric.annotation.Config(shadows=ReadingEngine.class)
    public void thirdRowTapReopensNativeHomophonesBeforeConfirming() throws Exception {
        offerReading();
        ime.reply=()->{
            if (ReadingEngine.section>=0) {
                assertEquals(0,ReadingEngine.section);
                ReadingEngine.section=-1;
                ReadingEngine.aside=true;
                MozkeyBridge.testSegments="";
                assertTrue(ic.setComposingText("",1));
                assertTrue(ic.finishComposingText());
                assertEquals("きかう",text());
            } else if (ReadingEngine.restore!=null) {
                assertEquals("A\tきかい",ReadingEngine.restore);
                ReadingEngine.restore=null;
                ReadingEngine.aside=false;
                MozkeyBridge.testSegments="機会\tきかい\t0\n";
                assertTrue(ic.setComposingText("機会",1));
            } else if (ReadingEngine.focus==0) {
                MozkeyBridge.testSegments="機会\tきかい\t1\n";
            }
        };
        try {
            pressVisibleForm("きかい","きかい",400);
            assertEquals("機会",text());
            assertEquals(0,ReadingEngine.focus);
            assertEquals("きかい",SegmentStrip.currentReading());
            assertNull(SoftCommit.qwertyChoice());
            MozkeyBridge.testSegments="機械\tきかい\t1\n";
            assertTrue(ic.setComposingText("機械",1)); // native row two
            SoftCommit.qwertyKey(null,true);
            assertTrue(ic.commitText("機械",1));
            assertEquals("機械",text());
        } finally {
            MozkeyBridge.testSegments="";
            ime.reply=null;
        }
    }

    @Test @org.robolectric.annotation.Config(shadows=ReadingEngine.class)
    public void nextTouchCannotBeMistakenForAnEmptyEngineReply() throws Exception {
        offerReading();
        try {
            assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),true));
            ReadingEngine.aside=true;
            SoftCommit.newTouch();
            SoftCommit.qwertyKey(null,false);
            assertTrue(ic.setComposingText("",1));
            assertEquals("",text());
            assertFalse(ReadingEngine.aside);
            ShadowLooper.idleMainLooper(700,java.util.concurrent.TimeUnit.MILLISECONDS);
            assertEquals(-1,ReadingEngine.focus);
            assertNull(ReadingEngine.restore);
        } finally {
            MozkeyBridge.testSegments="";
            ReadingEngine.aside=false;
        }
    }

    @Test @org.robolectric.annotation.Config(shadows=ReadingEngine.class)
    public void twelveKeyUsesItsOwnModeToReopenTheReading() throws Exception {
        flickBoard(true);
        mode(Settings.QWERTY_JA,"off");
        mode(Settings.FLICK_JA,"suggest");
        try {
            flickType("ありかとう");
            assertEquals(1,expectFlick("ありがとう"));
            MozkeyBridge.testSegments="ありかとう\tありかとう\t0\n";
            ReadingEngine.aside=false;
            ReadingEngine.section=ReadingEngine.focus=-1;
            ReadingEngine.restore=null;
            ime.reply=()->{
                if (ReadingEngine.section==0) {
                    ReadingEngine.section=-1;
                    ReadingEngine.aside=true;
                    ic.setComposingText("",1);
                } else if (ReadingEngine.restore!=null) {
                    assertEquals("A\tありがとう",ReadingEngine.restore);
                    ReadingEngine.restore=null;
                    ReadingEngine.aside=false;
                    MozkeyBridge.testSegments="ありがとう\tありがとう\t0\n";
                    ic.setComposingText("ありがとう",1);
                }
            };
            pressVisibleForm("ありがとう","ありがとう",400);
            assertEquals(0,ReadingEngine.focus);
            assertEquals("ありがとう",text());
            assertNull(SoftCommit.qwertyChoice());
            assertTrue(ic.commitText("有難う",1));
            assertEquals("有難う",text());
        } finally {
            ime.reply=null;
            MozkeyBridge.testSegments="";
        }
    }

    @Test @org.robolectric.annotation.Config(shadows=ReadingEngine.class)
    public void editorRestartCancelsReopenEvenForIdenticalText() throws Exception {
        offerReading();
        try {
            QwertyInput.Choice choice=SoftCommit.qwertyChoice();
            assertTrue(SoftCommit.qwertySelect(choice,true));
            assertEquals(0,ReadingEngine.section);
            ReadingEngine.aside=true;
            connection();
            assertTrue(ic.setComposingText("きかう",1));
            ShadowLooper.idleMainLooper(700,java.util.concurrent.TimeUnit.MILLISECONDS);
            assertFalse(ReadingEngine.aside);
            assertEquals(-1,ReadingEngine.section);
            assertNull(ReadingEngine.restore);
            assertEquals(-1,ReadingEngine.focus);
            assertEquals("きかう",text());
        } finally {
            MozkeyBridge.testSegments="";
        }
    }

    @Test public void twoSlipsThroughNineKeysAcrossAllModes() throws Exception {
        keyboard(true, false);
        for (String setting : new String[]{"suggest", "auto", "off"}) {
            for (boolean fragment : new boolean[]{false, true}) {
                connection();
                mode(Settings.QWERTY_JA, setting);
                String shown = japaneseTaps("KONNIRIJA", fragment);
                assertEquals(fragment ? "こんいりじゃ" : "こんにりじゃ", shown);
                QwertyInput.Choice c = SoftCommit.qwertyChoice();
                if ("off".equals(setting)) {
                    assertNull(c);
                } else {
                    assertNotNull(c);
                    assertEquals(3, c.size());
                    assertEquals("こんにちは", c.replacement);
                    assertEquals("こんにちわ", c.alternative);
                    assertEquals("auto".equals(setting), c.selected);
                    View bar = (View) field(SegmentStrip.class, "correctionRow").get(null);
                    for (int i = 0; i < c.size(); i++)
                        assertTrue(SettingsScreensTest.find(bar, c.at(i)).isShown());
                }
                assertEquals(shown, text());
                finishJapanese(shown, "auto".equals(setting) ? "こんにちは" : shown);
            }
        }
    }

    @Test public void thirdFormIsTappableAndDeferred() throws Exception {
        keyboard(true, false);
        for (String setting : new String[]{"suggest", "auto"}) {
            connection();
            mode(Settings.QWERTY_JA, setting);
            String typed = japaneseTaps("KONNIRIJA", false);
            tapVisibleForm("こんにちわ");
            assertEquals(typed, text());
            finishJapanese(typed, "こんにちわ");
        }
    }

    @Test public void eitherOriginalOrFirstFormCanBeSelected() throws Exception {
        keyboard(true, false);
        mode(Settings.QWERTY_JA, "auto");
        String typed = japaneseTaps("KONNIRIJA", true);
        tapVisibleForm(typed);
        finishJapanese(typed, typed);
        connection();
        mode(Settings.QWERTY_JA, "suggest");
        typed = japaneseTaps("KONNIRIJA", false);
        tapVisibleForm("こんにちは");
        finishJapanese(typed, "こんにちは");
    }

    @Test public void alternativeCannotLeakIntoANewWordOrField() {
        type(JAPANESE, "こんにりじゃ");
        QwertyInput.Choice c = SoftCommit.qwertyChoice();
        assertFalse(SoftCommit.qwertySelect(c, 3));
        assertTrue(SoftCommit.qwertySelect(c, 2));
        type(JAPANESE, "こんにりじゃない");
        assertFalse(SoftCommit.qwertySelect(c, 2));
        ic.commitText("こんにりじゃない", 1);
        assertEquals("こんにりじゃない", text());
        connection();
        type(JAPANESE, "こんにりじゃ");
        assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(), 2));
        ime.info = normal();
        ic.commitText("こんにりじゃ", 1);
        assertEquals("こんにりじゃ", text());
    }

    @Test public void otherPhrasesAndDistantKeys() {
        QwertyCorrection.Match second = model.suggest(JAPANESE, japaneseDraft("KONVANJA", true));
        assertEquals("こんばんは", second.value);
        assertEquals("こんばんわ", second.alternative);
        assertFalse(second.confident);
        QwertyCorrection.Match third = model.suggest(JAPANESE, japaneseDraft("ARIGAYOI", false));
        assertEquals("ありがとう", third.value);
        assertFalse(third.confident);
        assertNull(model.suggest(JAPANESE, japaneseDraft("KONNIRIKA", false)));
    }

    @Test public void transpositionPlusNeighborIsOnlySuggestedForShorterInput() throws Exception {
        keyboard(true, false);
        mode(Settings.QWERTY_JA, "auto");
        String draft = japaneseTaps("ARIGAYUO", false);
        assertEquals("ありがゆお", draft);
        assertEquals("ありがとう", SoftCommit.qwertyChoice().replacement);
        assertFalse(SoftCommit.qwertyChoice().selected);
        finishJapanese(draft, draft);
    }

    @Test public void bundledCommonReadingsAndEnglishWordsAreNeverChanged() throws Exception {
        DictionaryLoader data = DictionaryLoader.fromZipFile(new File(System.getProperty(
            "qwerty.dict", "../../patches/src/main/resources/panta/meltype/meltype_dict.zip")));
        int ja = 0, en = 0;
        for (String line : DictionaryLoader.dataLines(data.read("readings.txt"))) {
            int tab = line.indexOf('\t');
            String word = (tab >= 0 ? line.substring(0, tab) : line).trim();
            if (word.length() < 3 || word.length() > 28) continue;
            assertNull(word, model.suggest(JAPANESE, word));
            ja++;
        }
        for (String line : DictionaryLoader.dataLines(data.read("english-words.txt"))) {
            String word = line.trim();
            if (word.length() < 3 || word.length() > 28) continue;
            assertNull(word, model.suggest(ENGLISH, word));
            en++;
        }
        assertTrue(ja > 10000);
        assertTrue(en > 190000);
    }

    @Test public void twoPhysicalNsCanOfferANonDestructiveAlternative() throws Exception {
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"auto");
        for(String[] pair:new String[][]{{"KONNICHIWA","こんにちわ"},{"KONNITIHA","こんにちは"},
                {"ONNANOKO","おんなのこ"}}) {
            String raw=japaneseTaps(pair[0],true);
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            assertNotNull(raw,c);
            assertFalse(c.selected);
            assertEquals(pair[1],c.replacement);
            assertEquals(raw,text());
            if (pair[0].equals("KONNITIHA")) {
                tapVisibleForm(pair[1]);
                finishJapanese(raw,pair[1]);
            } else finishJapanese(raw,raw);
            connection();
        }
        String known=japaneseTaps("KONNICHIWA",false);
        assertEquals("こんにちわ",known);
        assertNull(SoftCommit.qwertyChoice());
        finishJapanese(known,known);
        connection();
        Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_TOUCH,false).commit();
        String raw=japaneseTaps("KONNICHIWA",true);
        finishExtra();
        assertNull(SoftCommit.qwertyChoice());
        finishJapanese(raw,raw);
    }

    @Test public void realWordsAndTechnicalTermsArePreserved() {
        for (String s : new String[]{"KONNITIHA","KONNICHIHA","KONNICHIWA","KONNITIWA",
                 "KONBANHA","KONBANWA","ARIGATOU","OHAYOU","NIHONGO","YOROSIKU"}) {
            for (boolean fragment : new boolean[]{false, true})
                assertNull(s, model.suggest(JAPANESE, japaneseDraft(s, fragment)));
        }
        for (String s : new String[]{"KONNIRIJA","konnirija","GitHub","SwiftKey","Gboard","Android",
                "Kotlin","Python","TypeScript","JavaScript","Kubernetes","HTTP","USB","OAuth2","Wi-Fi",
                "git_commit","C++","Node.js","SDK","API","ADB","adb","Pixel10Pro"}) {
            assertNull(s, model.suggest(ENGLISH, s));
            assertNull(s, model.suggest(JAPANESE, s));
        }
        assertNull(model.suggest(JAPANESE, "こんにりじゃ2"));
        assertNull(model.suggest(JAPANESE, "こんにりじゃAPI"));
        mode(Settings.QWERTY_JA, "auto");
        type(JAPANESE, "KONNIRIJA");
        ic.commitText("KONNIRIJA", 1);
        assertEquals("KONNIRIJA", text());
    }

    @Test public void sensitiveFieldAndExistingConversionWinForTwoEdits() {
        mode(Settings.QWERTY_JA, "auto");
        ime.info.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;
        type(JAPANESE, "こんにりじゃ");
        assertNull(SoftCommit.qwertyChoice());
        ime.info = normal();
        connection();
        type(JAPANESE, "今日りじゃ");
        SoftCommit.qwertyReading("今日りじゃ", "こんにりじゃ");
        assertFalse(SoftCommit.qwertyChoice().selected);
        ic.commitText("今日は", 1);
        assertEquals("今日は", text());
    }

    @Test public void missingConsonantsDoublesAndMixedSlips() {
        String[][] examples = {{"ARIGTOU", "ありがとう"}, {"ARIGGATOU","ありがとう"},
            {"KONITIHA","こんにちは"}, {"ARIGATOUGOZIMASU","ありがとうございます"},
            {"ARUGSTOU","ありがとう"}, {"ARIGATPI","ありがとう"}, {"ONEGAISMASU","おねがいします"}};
        for (String[] pair: examples) {
            String reading = japaneseDraft(pair[0], true);
            QwertyCorrection.Match m = model.suggest(JAPANESE, reading);
            assertNotNull(pair[0]+" "+reading, m);
            assertEquals(pair[0],pair[1],m.value);
        }
        assertNull(model.suggest(JAPANESE,"あしたは"));
        assertNull(model.suggest(JAPANESE,"にほんごで"));
        assertNull(model.suggest(JAPANESE,"ありがとう！"));
        assertNull(model.suggest(JAPANESE,"a@ありgとう"));
    }

    @Test public void missingVowelAndTwoSlipsPassThroughTapAndCommit() throws Exception {
        keyboard(true,false);
        mode(Settings.QWERTY_JA, "auto");
        String draft = japaneseTaps("ARIGTOU",true);
        assertEquals("ありgとう", draft);
        assertEquals("ありがとう",SoftCommit.qwertyChoice().replacement);
        assertTrue(SoftCommit.qwertyChoice().selected);
        finishJapanese(draft,"ありがとう");
        connection();
        draft=japaneseTaps("ARUGSTOU",true);
        assertEquals("ありがとう",SoftCommit.qwertyChoice().replacement);
        assertFalse(SoftCommit.qwertyChoice().selected);
        assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),true));
        finishJapanese(draft,"ありがとう");
    }

    @Test public void missingKanaCanHaveTwoLegitimateReadings() {
        for (String[] p: new String[][]{{"たんじょいび","たんじょうび","おたんじょうび"},
                                      {"さよなた","さよなら","さようなら"}}) {
            QwertyCorrection.Match m = model.suggest(JAPANESE,p[0]);
            assertNotNull(m);
            assertEquals(p[1], m.value);
            assertEquals(p[2], m.alternative);
            assertFalse(m.confident);
        }
    }

    @Test public void strongerOptionCanBeReverted() throws Exception {
        keyboard(true,false);
        String draft=japaneseTaps("KONITIHA",true);
        assertEquals("こんにちは",SoftCommit.qwertyChoice().replacement);
        assertFalse(SoftCommit.qwertyChoice().selected);
        finishJapanese(draft,draft);
        connection();
        Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_STRONG,false).commit();
        draft=japaneseTaps("KONITIHA",true);
        assertNull(SoftCommit.qwertyChoice());
        finishJapanese(draft,draft);
        connection();
        Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_STRONG,true).commit();
        mode(Settings.QWERTY_JA,"auto");
        draft=japaneseTaps("KONITIHA",true);
        finishJapanese(draft,"こんにちは");
    }

    @Test public void regionalEndingsPreserveAlternativeRomanSpellings()throws Exception{
        Field weights=field(QwertyInput.class,"large");Object previous=weights.get(null);
        try{
            weights.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            keyboard(true,false);mode(Settings.QWERTY_JA,"auto");mode(Settings.QWERTY_DEEP,"on");
            for(String pair:new String[]{"tasukarumonnse たすかるもんで","tasukarumonse たすかるもんで",
                    "tasukarugennre たすかるげんて","kyouyalenn きょうやけん"}){
                String[] p=pair.split(" ");
                connection();
                String shown=edgeTaps(true,p[0],"........................".substring(0,p[0].length()));
                finishExtra();int pick=expectFlick(p[1]);assertFalse(SoftCommit.qwertyChoice().selected);
                assertEquals(shown,text());assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),pick));
                finishJapanese(shown,p[1]);
            }
        }finally{weights.set(null,previous);}
    }
    @Test public void competingRegionalReadingsAndGapsNeedAnExplicitTap() throws Exception {
        Field weights=field(QwertyInput.class,"large");
        Object previous=weights.get(null);
        try {
            weights.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            keyboard(true,false);
            mode(Settings.QWERTY_JA,"auto");
            mode(Settings.QWERTY_DIALECT,"all");
            mode(Settings.QWERTY_DEEP,"on");
            for (String[] row:new String[][]{{"ssatte","ささって","あさって"},
                    {"mataaitta","またあいた","またあした"},{"daijoubua","だいじょうぶばい","だいじょうぶ"},
                    {"nmarumai","なまらうまい"},{"sanee","そだねー"},{"shpru","しょーる"}}) {
                for (boolean choose:new boolean[]{false,true}) {
                    connection();
                    String shown=edgeTaps(true,row[0],"..............".substring(0,row[0].length()));
                    finishExtra();
                    QwertyInput.Choice c=SoftCommit.qwertyChoice();
                    assertNotNull(row[0]+" "+shown,c);
                    assertFalse(row[0],c.selected);
                    assertTrue(row[0]+" "+c.replacement+"/"+c.alternative+"/"+c.reserve,
                            row[1].equals(c.replacement) || row[1].equals(c.alternative) || row[1].equals(c.reserve));
                    if(row.length>2) assertEquals(row[2],c.replacement);
                    assertEquals(shown,text());
                    if(choose) tapVisibleForm(row[1]);
                    assertEquals(shown,text());
                    finishJapanese(shown,choose?row[1]:shown);
                }
            }
            mode(Settings.QWERTY_DIALECT,"off");
            connection();
            String draft=edgeTaps(true,"nmarumai","........");
            finishExtra();
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            assertTrue(c==null || !"なまらうまい".equals(c.replacement) &&
                    !"なまらうまい".equals(c.alternative) && !"なまらうまい".equals(c.reserve));
            finishJapanese(draft,draft);
        } finally { weights.set(null,previous); }
    }

    @Test public void delayedWordKeepsVisibleJapanesePrefixAndOnlyChangesOnTap() throws Exception {
        Field weights=field(QwertyInput.class,"large");
        Object previous=weights.get(null);
        try {
            weights.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            keyboard(true,false);
            mode(Settings.QWERTY_JA,"auto");
            mode(Settings.QWERTY_DEEP,"on");
            for (String[] c:new String[][]{{"今日も","きょうも","せんtくもんp","せんたくもの"},
                    {"私の","わたしの","しんじゃまえん","しんかんせん"},
                    {"明日は","あしたは","せdshs","せっしゃ"},
                    {"あしたは","あしたは","まちあせ","まちあわせ"},
                    {"はい、","はい、","あおぞらdrんしゃ","あおぞらでんしゃ"}}) {
                for(boolean choose:new boolean[]{false,true}) {
                    connection();
                    String shown=c[0]+c[2],expected=c[0]+c[3];
                    type(JAPANESE,shown);
                    SoftCommit.qwertyReading(shown,c[1]+c[2]);
                    finishExtra();
                    QwertyInput.Choice option=SoftCommit.qwertyChoice();
                    assertNotNull(shown,option);
                    assertEquals(expected,option.replacement);
                    assertFalse(option.selected);
                    assertEquals(shown,text());
                    if(choose) tapVisibleForm(expected);
                    finishJapanese(shown,choose?expected:shown);
                }
            }
        } finally { weights.set(null,previous); }
    }

    @Test public void mixedEdgeAfterKanjiHasNoPrefixKeystrokes() throws Exception {
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"auto");
        mode(Settings.QWERTY_DEEP,"off");
        for(boolean choose:new boolean[]{true,false}) {
            connection();
            String phonetic=edgeTaps(true,"kyoumohtiikumei","<........>.....");
            assertEquals("きょうもhちいくめい",phonetic);
            String visible="今日もhちいくめい";
            assertTrue(ic.setComposingText(visible,1));
            SoftCommit.qwertyReading(visible,phonetic);
            finishExtra();
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            assertNotNull(c);
            assertFalse(c.selected);
            assertEquals("今日もひとくめい",c.replacement);
            if (choose) tapVisibleForm(c.replacement);
            finishJapanese(visible,choose?c.replacement:visible);
        }
    }

    @Test public void prefixHintsNeverBecomeSuffixHints() {
        String left="kyoumo",right="htiikumei",all=left+right;
        JapaneseTail span=JapaneseTail.locate(model,"今日もhちいくめい","きょうもhちいくめい","all",null);
        assertNotNull(span);
        for(int i=0;i<3;i++) {
            TouchEvidence tap=new TouchEvidence();
            for(int j=0;j<all.length();j++) {
                char c=i==2 && j==0 ? 'o' : all.charAt(j);
                tap.tap(c,j==0?'j': j==9 && i!=0 ? 'o':(char)0);
            }
            TouchEvidence cut=span.hints(tap);
            if (i==0) {
                // The suffix has its own doubled i, but no edge of its own.
                assertNotNull(cut);
                assertTrue(cut.matchesRepeat(right));
                assertEquals(0,cut.count);
                assertNull(cut.edges());
            } else if (i==2) assertNull(cut);
            else {
                assertNotNull(cut);
                assertTrue(cut.matches(right));
                assertEquals(1,cut.count);
                assertEquals("htiokumei",cut.change(right,1));
                tap.reset();
                assertTrue(cut.matches(right));
            }
        }
        TouchEvidence onlyLeft=new TouchEvidence();
        String plain="kyoumoaukitonn";
        for(int i=0;i<plain.length();i++) onlyLeft.tap(plain.charAt(i),i==0?'j':(char)0);
        assertNull(onlyLeft.suffix(plain,6));
        TouchEvidence t=new TouchEvidence();
        for(char c:"houumonnai".toCharArray()) t.tap(c,(char)0);
        TouchEvidence joined=t.suffix("houumonnai",3);
        assertTrue(joined.ambiguousN());
        assertFalse(joined.repeatedVowel());
        assertNull(t.suffix("houumonnai",7));
    }

    // Fixed keyboard geometry. Normal imprecision on the other letters can
    // supply more than three weak edges, even in an otherwise accurate word.
    private void rimKey(char c,int offset) {
        String[] rows={"1234567890","qwertyuiop","asdfghjkl","zxcvbnm"};
        for(int y=0;y<rows.length;y++){
            int x=rows[y].indexOf(c);
            if(x>=0){
                key(x*39+(y==0?19:offset),452+48*y+(y==0?38:20));
                return;
            }
        }
        fail("unknown key");
    }

    private void rimDraft(String taps,String edges,String draft) {
        for(int i=0;i<taps.length();i++) {
            char c=taps.charAt(i);
            rimKey(c,edges.charAt(i)=='!'?2:33);
        }
        assertTrue(ic.setComposingText(draft,1));
    }

    @Test public void narrowBoundarySurvivesEarlierWeakTapsAndRequiresSelection() throws Exception {
        keyboard(true,false,true);
        mode(Settings.QWERTY_JA,"auto");
        mode(Settings.QWERTY_LEARN,"off");
        for(boolean select:new boolean[]{false,true}){
            connection();
            rimDraft("yasumomasu",".....!....","やすもます");
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            assertNotNull(c);assertFalse(c.selected);
            int at=1;
            while(at<c.size() && !"やすみます".equals(c.at(at)))at++;
            assertTrue(at<c.size());
            if(select)assertTrue(SoftCommit.qwertySelect(c,at));
            SoftCommit.qwertyKey(null,true);
            ic.commitText("やすもます",1);
            assertEquals(select?"やすみます":"やすもます",text());
        }
    }

    @Test public void bottomNumberRimCanRestoreAShortSyllableButNotAnAmount() throws Exception {
        keyboard(true,false,true);
        mode(Settings.QWERTY_JA,"auto");
        rimDraft("ak8","...","あk8");
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        assertNotNull(c);assertFalse(c.selected);
        assertTrue("あき".equals(c.replacement) || "あき".equals(c.alternative));
        SoftCommit.qwertyKey(null,true);
        ic.commitText("あk8",1);
        assertEquals("あk8",text());
        connection();
        Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_NUMBERS,false).commit();
        rimDraft("ak8","...","あk8");
        assertNull(SoftCommit.qwertyChoice());
    }

    @Test public void twoBoundariesPreserveTheMappedConvertedPrefixAndDoNotFinishTheVerb(){
        RimTaps r=new RimTaps();
        for(int i=0;i<9;i++)r.tap("oyogomaso".charAt(i),i==4||i==8?'i':(char)0);
        String display="海で泳ご魔素",reading="うみでおよごまそ";
        java.util.List<String[]> parts=java.util.Arrays.asList(new String[]{"海で","うみで","0"},
            new String[]{"泳ご","およご","0"},new String[]{"魔素","まそ","0"});
        QwertyInput.Choice c=r.converted(model,display,reading,RegionalJapanese.ALL,parts);
        assertNotNull(c);
        assertFalse(c.selected);
        assertEquals("海でおよぎまし",c.replacement);
        assertEquals(2,c.prefixLength);
        assertNull(r.converted(model,display+"。",reading,RegionalJapanese.ALL,parts));
        assertNull(r.converted(model,display,reading+"た",RegionalJapanese.ALL,parts));
        parts.get(1)[2]="1";
        assertNull(r.converted(model,display,reading,RegionalJapanese.ALL,parts));
        r.clear();
        assertNull(r.repair(model,"およごまそ",RegionalJapanese.ALL));
    }

    @Test public void rimAlternativesRejectOtherWordsIdentifiersAndDetachedEdges(){
        RimTaps r=new RimTaps();
        for(String keys:new String[]{"ohayou","ak8","asita","k8","romaji"}){
            r.clear();
            for(char k:keys.toCharArray())r.tap(k,k=='8'||k=='o'?'i':(char)0);
            for(String safe:new String[]{"おはよう","あした","あ8じ","あk88","あk8.com","あK8","８月","ABC","ろまじ"})
                assertNull(r.repair(model,safe,RegionalJapanese.ALL));
        }
        r.clear();
        for(char c:"ak8".toCharArray())r.tap(c,c=='8'?'i':(char)0);
        assertEquals("あき",r.repair(model,"あk8",RegionalJapanese.ALL));
        assertNull(r.repair(model,"あk7",RegionalJapanese.ALL));
        for(int j=0;j<16;j++)r.tap('a',(char)0);
        assertNull(r.repair(model,"あk8",RegionalJapanese.ALL));
    }

    @Test public void narrowRimIsScopedToAnEnabledCurrentDraft() throws Exception {
        keyboard(true,false,true);
        mode(Settings.QWERTY_JA,"suggest");
        mode(Settings.QWERTY_LEARN,"off");
        String draft="やすもます";
        Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_TOUCH,false).commit();
        rimDraft("yasumomasu",".....!....",draft);
        assertNull(SoftCommit.qwertyChoice());
        Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_TOUCH,true).commit();
        connection();
        rimDraft("yasumomasu",".....!....",draft);
        QwertyInput.Choice old=SoftCommit.qwertyChoice();
        assertNotNull(old);
        connection();
        assertFalse(SoftCommit.qwertySelect(old,1));
        mode(Settings.QWERTY_JA,"off");
        rimDraft("yasumomasu",".....!....",draft);
        assertNull(SoftCommit.qwertyChoice());
    }

    private void saveFit(float dx,float dy)throws Exception{
        java.util.concurrent.atomic.AtomicBoolean saved=new java.util.concurrent.atomic.AtomicBoolean();
        mode(Settings.QWERTY_LEARN,"learn");
        TapProfiles.save(ime,false,TapCalibrationTest.train(dx,dy),
                QwertyLearning.generation(),saved::set);
        flushed();ShadowLooper.idleMainLooper(30,java.util.concurrent.TimeUnit.MILLISECONDS);
        assertTrue(saved.get());
        mode(Settings.QWERTY_LEARN,"read");
    }

    @Test public void lessonThroughKeyboardFrameThenFittedCandidateNeedsSelection()throws Exception{
        keyboard(true,false,true);
        mode(Settings.QWERTY_JA,"auto");
        TapProfiles.invalidate();
        TutorialActivity a=Robolectric.buildActivity(TutorialActivity.class).setup().get();
        TapCoach coach=TapCoachTest.open(a);
        try{
            assertNull(TapProfiles.active(ime));
            TapCoachTest.press(a.getWindow().getDecorView(),"測定を始める");
            TapCoachTest.bind(a,ime);
            for(String[] d:TapCalibration.DRILLS)
                for(char c:d[1].toCharArray())rimKey(c,29);
            TapCoachTest.tick();
            assertFalse(Tutorial.active());
            assertEquals("",text());
            assertNull(TapProfiles.current(false));
            TapCoachTest.press(a.getWindow().getDecorView(),"この調整を保存");
            TapCoachTest.drain();
            ime.info=normal();
            assertTrue(TapProfiles.active(ime).shift('i',false)>=12);
            for(boolean select:new boolean[]{false,true}){
                connection();
                for(char c:"yasumomasu".toCharArray())rimKey(c,c=='o'?6:19);
                assertTrue(ic.setComposingText("やすもます",1));
                QwertyInput.Choice choice=SoftCommit.qwertyChoice();
                assertNotNull(choice);
                assertFalse(choice.selected);
                int at=1;
                while(at<choice.size() && !"やすみます".equals(choice.at(at)))at++;
                assertTrue(at<choice.size());
                if(select)assertTrue(SoftCommit.qwertySelect(choice,at));
                SoftCommit.qwertyKey(null,true);
                ic.commitText("やすもます",1);
                assertEquals(select?"やすみます":"やすもます",text());
            }
        }finally{
            coach.dispose();a.finish();TapProfiles.invalidate();
        }
    }

    @Test public void fittedMissRespectsUserControlsPrivateFieldsAndMismatch()throws Exception{
        keyboard(true,false,true);
        mode(Settings.QWERTY_JA,"auto");
        try{
            saveFit(.25f,-.22f);
            assertNotNull(TapProfiles.active(ime));
            for(String flag:new String[]{Settings.QWERTY_FIT,Settings.QWERTY_TOUCH,
                    Settings.QWERTY_STRONG,"use_history_suggest"}){
                Settings.prefs(ime).edit().putBoolean(flag,false).commit();
                assertNull(TapProfiles.active(ime));
                connection();
                for(char c:"yasumomasu".toCharArray())rimKey(c,c=='o'?6:19);
                ic.setComposingText("やすもます",1);
                assertNull(SoftCommit.qwertyChoice());
                Settings.prefs(ime).edit().remove(flag).commit();
            }
            ime.info.inputType|=InputType.TYPE_TEXT_VARIATION_PASSWORD;
            assertNull(TapProfiles.active(ime));
            ime.info=normal();ime.info.imeOptions=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
            assertNull(TapProfiles.active(ime));ime.info=normal();
            mode(Settings.QWERTY_LEARN,"off");assertNull(TapProfiles.active(ime));
            mode(Settings.QWERTY_LEARN,"read");assertNotNull(TapProfiles.active(ime));
            connection();
            rimKey('a',19);rimKey('k',19);key(7*39+19,452+31);
            ic.setComposingText("あk8",1);
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            assertNotNull(c);assertFalse(c.selected);
            assertTrue("あき".equals(c.replacement) || "あき".equals(c.alternative));
            SoftCommit.qwertyKey(null,true);ic.commitText("あk8",1);
            assertEquals("あk8",text());
            Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_NUMBERS,false).commit();
            connection();
            rimKey('a',19);rimKey('k',19);key(7*39+19,452+31);
            ic.setComposingText("あk8",1);
            assertNull(SoftCommit.qwertyChoice());
            saveFit(-.25f,.21f);
            connection();
            for(char k:"yasumomasu".toCharArray())rimKey(k,k=='o'?6:19);
            ic.setComposingText("やすもます",1);
            assertNull(SoftCommit.qwertyChoice());
        }finally{TapProfiles.invalidate();}
    }

    /** Optional paired replay on held-out readings. Identical editor, mode and
     * raw motion events. Only the fit differs. No text is emitted. */
    @Test public void replayCalibratedTaps()throws Exception{
        String file=System.getProperty("mesh.fitReplay");
        if(file==null)return;
        keyboard(true,false,true);
        mode(Settings.QWERTY_JA,"auto");
        mode(Settings.QWERTY_DEEP,"off");
        RomajiDetector parser=new RomajiDetector();
        java.util.List<String> pool=new java.util.ArrayList<>();
        java.util.Set<String> drills=new java.util.HashSet<>();
        for(String[] drill:TapCalibration.DRILLS)drills.add(drill[0]);
        for(String[] drill:TapCalibration.MORE)drills.add(drill[0]);
        for(String line:java.nio.file.Files.readAllLines(new File(file).toPath())){
            String[] pair=line.split("\t");
            if(pair.length<2 || drills.contains(pair[0]))continue;
            String word=pair[1].split(" ")[0];
            if(word.matches("[a-z]{8,14}"))pool.add(word);
        }
        java.util.Collections.shuffle(pool,new java.util.Random(Long.getLong("mesh.fitSeed",512779L)));
        String rows=" qwertyuiop asdfghjkl zxcvbnm ";
        int limit=Integer.getInteger("mesh.samples",100);
        try{
            for(String kind:new String[]{"clean","centre","right","left","two","digit","up"}){
                boolean number=kind.equals("digit"),upper=kind.equals("up"),clean=kind.equals("clean");
                boolean left=kind.equals("left");
                int[] baseline=new int[limit];
                String[] committed=new String[limit];
                for(String who:new String[]{"off","opposite","fit"}){
                    int dir=(left?-1:1)*(who.equals("opposite")?-1:1);
                    saveFit(.24f*dir,-.21f*dir);
                    Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_FIT,!who.equals("off")).commit();
                    int n=0,hit=0,top=0,offered=0,gain=0,loss=0,wrong=0,good=0,diff=0;
                    for(String word:pool){
                        if(n>=limit)break;
                        String target=parser.convertLenient(word,true);
                        if(!target.matches("[ぁ-ゖ]{3,}"))continue;
                        StringBuilder raw=new StringBuilder(word);
                        int need=clean?0:kind.equals("two")?2:1;
                        for(int i=word.length()-2;i>=1 && need>0;i--){
                            char original=word.charAt(i);
                            int x=rows.indexOf(original);
                            if(number){
                                if("iueo".indexOf(original)<0)continue;
                                raw.setCharAt(i,KeyErrors.NUMBERS.charAt(x-1));
                            }else if(upper){
                                if(x<=11)continue;
                                raw.setCharAt(i,rows.charAt(x-(x<21?11:10)));
                            }else{
                                char next=rows.charAt(x+(left?-1:1));
                                if(next==' ')continue;
                                raw.setCharAt(i,next);
                            }
                            need--;i--;
                        }
                        if(need!=0)continue;
                        String draft=parser.convertLenient(raw.toString(),true);
                        if(!clean && draft.equals(target))continue;
                        connection();
                        for(int i=0;i<raw.length();i++){
                            char k=raw.charAt(i);
                            boolean error=k!=word.charAt(i);
                            if(number && error){
                                key(39*KeyErrors.NUMBERS.indexOf(k)+19,452+30+n%4);
                            }else if(upper && error){
                                int x=rows.indexOf(k);
                                key(39*(x-(x<11?1:12))+19,(x<11?500:548)+38+n%4);
                            }else{
                                int offset=19;
                                if(clean && i==word.length()-2)offset=5+n%3;
                                if(error && !kind.equals("centre"))offset=left?33-n%3:5+n%3;
                                rimKey(k,offset);
                            }
                        }
                        ic.setComposingText(draft,1);finishExtra();
                        QwertyInput.Choice c=SoftCommit.qwertyChoice();
                        boolean found=false;
                        if(c!=null){
                            offered++;
                            if(target.equals(c.replacement))top++;
                            for(int j=1;j<c.size();j++)if(target.equals(c.at(j))){found=true;hit++;break;}
                        }
                        SoftCommit.qwertyKey(null,true);ic.commitText(draft,1);
                        if(text().equals(target))good++;
                        else if(!draft.equals(text()))wrong++;
                        if(who.equals("off")){
                            baseline[n]=found?1:0;committed[n]=text();
                        }else{
                            if(found && baseline[n]==0)gain++;
                            if(!found && baseline[n]==1)loss++;
                            if(!text().equals(committed[n]))diff++;
                        }
                        n++;
                    }
                    System.out.println("fitTest "+kind+" "+who+" n="+n+" hit="+hit+" first="+top+
                            " offer="+offered+" gain="+gain+" lost="+loss+" correctCommit="+good+
                            " wrongCommit="+wrong+" differentCommit="+diff);
                    assertTrue(n>0);
                    assertEquals(0,diff);
                    if(clean)assertEquals(n,good);
                }
            }
        }finally{TapProfiles.invalidate();}
    }

    @Test public void replayBoundaryTaps() throws Exception {
        String file=System.getProperty("mesh.replay");
        if(file==null)return;
        keyboard(true,false,true);
        mode(Settings.QWERTY_JA,"auto");
        mode(Settings.QWERTY_LEARN,"off");
        RomajiDetector parser=new RomajiDetector();
        java.util.List<String> pool=new java.util.ArrayList<>();
        for(String line:java.nio.file.Files.readAllLines(new File(file).toPath())){
            String keys=line.split("\t")[1].split(" ")[0];
            if(keys.matches("[a-z]{8,14}"))pool.add(keys);
        }
        java.util.Collections.shuffle(pool,new java.util.Random(Long.getLong("mesh.rimSeed",958741L)));
        String rows="qwertyuiop asdfghjkl zxcvbnm ";
        for(String kind:new String[]{"clean","centre","one","two","digit"}){
            int n=0,hit=0,top=0,offered=0,changed=0,correct=0,wrong=0;
            StringBuilder outcomes=new StringBuilder();
            for(String word:pool){
                if(n>=Integer.getInteger("mesh.samples",150))break;
                String target=parser.convertLenient(word,true);
                if(!target.matches("[ぁ-ゖ]{3,}"))continue;
                StringBuilder raw=new StringBuilder(word);
                int need="clean".equals(kind)?0:"two".equals(kind)?2:1;
                for(int i=word.length()-2;i>=1 && need>0;i--){
                    int x=rows.indexOf(word.charAt(i));
                    if("digit".equals(kind)){
                        if(x>=10 || "iueo".indexOf(word.charAt(i))<0)continue;
                        raw.setCharAt(i,KeyErrors.NUMBERS.charAt(x));
                    }else{
                        if(rows.charAt(x+1)==' ')continue;
                        raw.setCharAt(i,rows.charAt(x+1));
                    }
                    need--;i--;
                }
                if(need!=0)continue;
                String draft=parser.convertLenient(raw.toString(),true);
                if(!"clean".equals(kind) && draft.equals(target))continue;
                connection();
                for(int i=0;i<raw.length();i++){
                    int offset=raw.charAt(i)!=word.charAt(i) ? ("centre".equals(kind)?19:2)
                        : ("clean".equals(kind) && i==word.length()-2?2:i%2==0?33:19);
                    rimKey(raw.charAt(i),offset);
                }
                ic.setComposingText(draft,1);
                finishExtra();
                QwertyInput.Choice c=SoftCommit.qwertyChoice();
                int priorHit=hit;
                if(c!=null){
                    offered++;
                    if(target.equals(c.replacement))top++;
                    for(int j=1;j<c.size();j++)if(target.equals(c.at(j))){hit++;break;}
                }
                SoftCommit.qwertyKey(null,true);
                ic.commitText(draft,1);
                if(!draft.equals(text())){
                    changed++;
                    if(!target.equals(text()))wrong++;
                }
                if(target.equals(text()))correct++;
                outcomes.append(hit>priorHit?'1':'0');
                n++;
            }
            System.out.println("rimtest "+kind+" n="+n+" hit="+hit+" top="+top+
                " offered="+offered+" changed="+changed+" correct="+correct+" wrong="+wrong);
            if(Boolean.getBoolean("mesh.rimPairs"))System.out.println("pairs "+kind+" "+outcomes);
            assertTrue(n>0);
            if("clean".equals(kind))assertEquals(0,changed);
        }
    }

    // Optional reproducible replay of a dictionary split. These are simulated
    // IME events and fixed segment boundaries. No device history is used.
    @Test public void replayConvertedSentences() throws Exception {
        String file=System.getProperty("mesh.replay");
        java.util.List<String> pool=file==null
            ? java.util.Arrays.asList("arigatou","hikoukigumo","sentakuki","natsumatsuri",
                "aozoradensha","rekishikan","toshokan","sakuramochi","yukidaruma","sakurazaka")
            : new java.util.ArrayList<>();
        if(file!=null) {
            for(String line:java.nio.file.Files.readAllLines(new File(file).toPath())) {
                String keys=line.split("\t")[1].split(" ")[0];
                if(keys.matches("[a-z]{7,14}"))pool.add(keys);
            }
            java.util.Collections.shuffle(pool,new java.util.Random(240731));
        }
        String[][] prefix={{"本日","ほんじつ"},{"会社","かいしゃ"},{"明日","あした"},
                {"先週","せんしゅう"},{"図書館","としょかん"}};
        String[] kinds={"clean","near","missing","extra","swap","two"};
        RomajiDetector parser=new RomajiDetector();
        mode(Settings.QWERTY_JA,"auto");
        mode(Settings.QWERTY_LEARN,"off");
        mode(Settings.QWERTY_DEEP,"on");
        Field weights=field(QwertyInput.class,"large");
        Object previous=weights.get(null);
        try {
            weights.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            for(int k=0;k<kinds.length;k++) {
                int count=0,hits=0,first=0,unsafe=0,wrongPrefix=0,offered=0;
                java.util.Random rng=new java.util.Random(71043+k);
                for(String clean:pool) {
                    if(count>=Integer.getInteger("mesh.samples",150))break;
                    String goal=parser.convertLenient(clean,true);
                    if(!goal.matches("[ぁ-ゖ]{3,}")) continue;
                    int at=1+rng.nextInt(clean.length()-2);
                    StringBuilder raw=new StringBuilder(clean);
                    if(k==1 || k==5) {
                        for(int edit=0;edit<(k==1?1:2);edit++) {
                            int pos=edit==0 ? at : (at+3) % clean.length();
                            String board="qwertyuiop asdfghjkl zxcvbnm";
                            int a=board.indexOf(clean.charAt(pos));
                            int step=a==board.length()-1 || board.charAt(a+1)==' ' ? -1 :
                                    a==0 || board.charAt(a-1)==' ' || rng.nextBoolean()?1:-1;
                            raw.setCharAt(pos,board.charAt(a+step));
                        }
                    } else if(k==2)raw.deleteCharAt(at);
                    else if(k==3)raw.insert(at,(char)('a'+rng.nextInt(26)));
                    else if(k==4) {
                        raw.setCharAt(at,clean.charAt(at+1)); raw.setCharAt(at+1,clean.charAt(at));
                    }
                    String bad=parser.convertLenient(raw.toString(),true);
                    if(k!=0 && goal.equals(bad))continue;
                    String[] left=prefix[count%prefix.length];
                    String shown=left[0]+bad, target=left[0]+goal;
                    connection();
                    type(JAPANESE,shown);
                    SoftCommit.qwertySegments(shown,left[1]+bad,java.util.Arrays.asList(
                        new String[]{left[0],left[1],"0"},new String[]{bad,bad,"0"}),false);
                    finishExtra();
                    QwertyInput.Choice c=SoftCommit.qwertyChoice();
                    if(c!=null) {
                        offered++;
                        boolean hit=false,broken=false;
                        for(int idx=1;idx<c.size();idx++) {
                            hit |= target.equals(c.at(idx));
                            broken |= !c.at(idx).startsWith(left[0]);
                        }
                        if(hit) hits++;
                        if(target.equals(c.replacement))first++;
                        if(broken)wrongPrefix++;
                    }
                    SoftCommit.qwertyKey(null,true);
                    ic.commitText(shown,1);
                    if(!shown.equals(text()))unsafe++;
                    count++;
                }
                if(file!=null) System.out.println("replay "+kinds[k]+" n="+count+" hit="+hits+
                        " top="+first+" offered="+offered+" prefixLost="+wrongPrefix+" auto="+unsafe);
                assertEquals(0,unsafe);
                assertEquals(0,wrongPrefix);
                if(file==null && k==1)assertTrue(hits>0);
            }
        } finally { weights.set(null,previous); }
    }

    @Test public void unmarkedConvertedNounKeepsItsSurfaceWhenChoosingACorrection() throws Exception {
        mode(Settings.QWERTY_JA,"auto");
        keyboard(true,false);
        String shown="本日せんtくもんp",reading="ほんじつせんtくもんp";
        java.util.List<String[]> parts=java.util.Arrays.asList(
                new String[]{"本日","ほんじつ","0"},new String[]{"せんtくもんp","せんtくもんp","0"});
        assertNull(JapaneseTail.convertedEnd(model,"昨日せんtくもんp",reading,"all",parts));
        assertNull(JapaneseTail.convertedEnd(model,shown,"あしたせんtくもんp","all",parts));
        parts.get(0)[2]="1";
        assertNull(JapaneseTail.convertedEnd(model,shown,reading,"all",parts));
        parts.get(0)[2]="0";
        type(JAPANESE,shown);
        SoftCommit.qwertySegments(shown,reading,parts,false);
        finishExtra();
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        assertNotNull(c);
        assertEquals("本日せんたくもの",c.replacement);
        assertFalse(c.selected);
        tapVisibleForm(c.label(1),c.replacement);
        SoftCommit.qwertyKey(null,true);
        assertTrue(ic.commitText(shown,1));
        assertEquals("本日せんたくもの",text());
    }

    @Test public void oneFrequentWordCannotTeachALetterPairToOtherWords() throws Exception {
        dictionarySession();
        for(int i=0;i<6;i++)
            local.update(PersonalLexicon.decision(JAPANESE,"みずたまねき","みずたまねこ",false));
        assertNull(QwertyLearning.bias(ime));
        local.update(PersonalLexicon.decision(JAPANESE,"あおいねき","あおいねこ",false));
        float[] snapshot=QwertyLearning.bias(ime);
        assertNotNull(snapshot);
        for(int i=0;i<4;i++)
            local.update(PersonalLexicon.decision(JAPANESE,"あおいねき","あおいねこ",false));
        assertArrayEquals(snapshot,QwertyLearning.bias(ime),0f);
        local.update(PersonalLexicon.decision(JAPANESE,"あおいねき","",false));
        assertNull(QwertyLearning.bias(ime));
    }

    @Test public void convertedTailUsesOnlyAnExactSegmentMapping() throws Exception {
        String shown="今日も洗tくもんp",source="きょうもせんtくもんp";
        java.util.List<String[]> pieces=java.util.Arrays.asList(
                new String[]{"今日も","きょうも","0"},new String[]{"洗","せん","0"},
                new String[]{"tくもんp","tくもんp","0"});
        assertNull(JapaneseTail.locate(model,shown,source,"all",null));
        assertNull(JapaneseTail.locate(model,"明日も洗tくもんp",source,"all",pieces));
        mode(Settings.QWERTY_JA,"auto");
        type(JAPANESE,shown);
        SoftCommit.qwertySegments(shown,source,pieces,false);
        finishExtra();
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        assertNotNull(c);
        assertEquals("今日もせんたくもの",c.replacement);
        assertFalse(c.selected);
        SoftCommit.qwertySegments(shown,source,pieces,true);
        finishExtra();
        assertNull(SoftCommit.qwertyChoice());
        space(shown);
        assertEquals(shown+" ",text()); // Half width after an ASCII p.
    }

    @Test public void confirmedSuffixIsLearnedIndependentlyOfTheSentence() throws Exception {
        dictionarySession();
        mode(Settings.QWERTY_JA,"auto");
        String s="今日もせんtくもんp";
        type(JAPANESE,s);
        SoftCommit.qwertyReading(s,"きょうもせんtくもんp");
        finishExtra();
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        assertNotNull(c);
        assertTrue(SoftCommit.qwertySelect(c,1));
        ic.finishComposingText();
        flushed();
        assertEquals("今日もせんたくもの",text());
        assertEquals(1,local.index.preferences());
        assertEquals("せんたくもの",local.index.suggest(model,JAPANESE,"せんtくもんp",null,false).value);
        assertNull(local.index.suggest(model,JAPANESE,"きょうもせんtくもんp",null,false));
        connection();
        String b="明日もせんtくもんp";
        type(JAPANESE,b);
        SoftCommit.qwertyReading(b,"あしたもせんtくもんp");
        assertEquals("明日もせんたくもの",SoftCommit.qwertyChoice().replacement);
        assertFalse(SoftCommit.qwertyChoice().selected);
    }

    @Test public void apparentParticlesInsideWordsKeepTheirWholeWordCandidate() throws Exception {
        Field field=field(QwertyInput.class,"large");
        Object before=field.get(null);
        try {
            field.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            mode(Settings.QWERTY_DEEP,"on");
            for(String[] pair:new String[][]{{"こうとyどうぶつ","こうとうどうぶつ"},
                    {"あめのsじた","あめのした"},{"すごにをきかせる","すごみをきかせる"},
                    {"ゆびをつmwる","ゆびをつめる"},{"ともだちにはんるううdぷたい","ともだちにはんりゅうどうたい"}}) {
                type(JAPANESE,pair[0]);
                finishExtra();
                assertNotNull(pair[0],SoftCommit.qwertyChoice());
                assertEquals(pair[1],SoftCommit.qwertyChoice().replacement);
            }
            // The second syllable after a noun may be は, not part of a particle.
            type(JAPANESE,"私のはくわしょうせつ");
            SoftCommit.qwertyReading("私のはくわしょうせつ","わたしのはくわしょうせつ");
            finishExtra();
            assertNull(SoftCommit.qwertyChoice());
        } finally { field.set(null,before); }
    }

    @Test public void unavailableBoundaryOrNewInputCancelsTailWork() throws Exception {
        for(String x:new String[]{"あしたはしんかんせん","わたしのあさごはん","IDもせんtくもんp",
                "abc、しんじゃまえん","ねこは3ひき","あなたのSwiftKey","今日もりんご5こ"}) {
            type(JAPANESE,x);
            finishExtra();
            assertNull(x,SoftCommit.qwertyChoice());
        }
        type(JAPANESE,"今日もせんtくもんp");
        type(JAPANESE,"今日もせんたくもの");
        finishExtra();
        assertNull(SoftCommit.qwertyChoice());
        type(JAPANESE,"今日もせんtくもんp");
        ime.info=normal();
        finishExtra();
        assertNull(SoftCommit.qwertyChoice());
        Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_NET,false).commit();
        type(JAPANESE,"今日もせんtくもんp");
        finishExtra();
        assertNull(SoftCommit.qwertyChoice());
    }

    @Test public void correctionOfSuffixPreservesPrefixAndCursor() {
        mode(Settings.QWERTY_JA, "auto");
        type(JAPANESE,"今日もありgとう");
        assertEquals("今日もありがとう",SoftCommit.qwertyChoice().replacement);
        space("今日もありgとう");
        assertEquals("今日もありがとう\u3000",text());
        connection();
        type(JAPANESE,"今日もありgとう");
        SoftCommit.qwertyReading("今日もありgとう","きょうもありgとう");
        assertEquals("今日もありがとう",SoftCommit.qwertyChoice().replacement);
        assertFalse(SoftCommit.qwertyChoice().selected);
        assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),true));
        ic.finishComposingText();
        assertEquals("今日もありがとう",text());
        connection();
        type(JAPANESE,"きょうもありgとう");
        assertNotNull(SoftCommit.qwertyChoice());
        ic.setSelection(1,1);
        assertNull(SoftCommit.qwertyChoice());
    }

    private static float[] layout() {
        String[] rows={"qwertyuiop","asdfghjkl","zxcvbnm"};
        float[] coords=new float[54];
        for(int y=0;y<3;y++) for(int x=0;x<rows[y].length();x++) {
            int i=2*(rows[y].charAt(x)-'a');
            coords[i]=(x+.5f+(10-rows[y].length())*.5f)/10;
            coords[i+1]=(y+.5f)/3;
        }
        return coords;
    }

    private static QwertyCorrection.Match swipe(String typed, String reading) {
        float[] c=layout(), path=new float[typed.length()*3];
        for(int i=0;i<typed.length();i++) {
            int j=2*(typed.charAt(i)-'a');
            path[3*i]=c[j]; path[3*i+1]=c[j+1]; path[3*i+2]=i==0?0:95;
        }
        return JapaneseGlide.predict(model,reading,new String[]{reading+"\t0\t1\t0"},path,c);
    }

    @Test public void pathSupportsAlternativeSpellingsAndSkippedCorner() {
        assertEquals("よろしく",swipe("yoroshiku","よろしい").value);
        assertEquals("こんにちは",swipe("konnitiha","こもちは").value);
        assertEquals("こんにちわ",swipe("konnichiwa","こみちわ").value);
        assertEquals("ありがとう",swipe("arigtou","ありぎょう").value);
        assertNull(swipe("arigatou","ありがとう"));
        assertNull(swipe("aaaaaaa","あああ"));
        assertNull(JapaneseGlide.predict(model,"あ",new String[0],null,layout()));
    }

    private void glideKeys() throws Exception { glideKeys("",""); }

    private void glideKeys(String prefix,String context) throws Exception {
        keyboard(true,false);
        key(60,520);
        StringBuilder taps=new StringBuilder();
        if (!prefix.isEmpty()) {
            @SuppressWarnings("unchecked")
            java.util.List<String[]> s=(java.util.List<String[]>)field(SegmentStrip.class,"segments").get(null);
            s.clear();
            s.add(new String[]{prefix,context,"0"});
        }
        for (int i=0;i<26;i++) {
            View key=keys.getChildAt(i);
            key.setOnTouchListener((v,e) -> {
                if (e.getActionMasked()==MotionEvent.ACTION_UP) {
                    taps.append(v.getContentDescription());
                    String draft=japaneseDraft(taps.toString(),true);
                    ic.setComposingText(prefix+draft,1);
                    if (!prefix.isEmpty()) SoftCommit.qwertyReading(prefix+draft,context+draft);
                }
                return true;
            });
        }
    }

    private TextView recoveryButton(String value) throws Exception {
        ShadowLooper.idleMainLooper(150,java.util.concurrent.TimeUnit.MILLISECONDS);
        View row=(View)field(SegmentStrip.class,"segRow").get(null);
        TextView v=SettingsScreensTest.find(row,value);
        assertNotNull(v);
        assertTrue(v.isShown() && v.getWidth()>0);
        return v;
    }

    private void pressRecovery(TextView v) {
        int[] target=new int[2],origin=new int[2];
        v.getLocationInWindow(target);
        root.getLocationInWindow(origin);
        int x=target[0]-origin[0]+v.getWidth()/2;
        int y=target[1]-origin[1]+v.getHeight()/2;
        assertTrue(SegmentStrip.onStrip(x,y));
        key(x,y);
        ShadowLooper.idleMainLooper(100,java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    @Test public void emptyNativeReadingOffersAnExplicitChoiceEvenInAuto() throws Exception {
        glideKeys();
        mode(Settings.QWERTY_JA,"auto");
        QwertyCorrection.Match candidate=swipe("yoroshiku","");
        assertEquals("よろしく",candidate.value);
        assertFalse(candidate.confident);
        Glide.offerEmpty(SegmentStrip.glideEpoch(),"",model,candidate);
        TextView choice=recoveryButton("よろしく");
        assertEquals("",text());
        pressRecovery(choice);
        assertEquals("よろしく",text());
        choice.performClick();
        finishJapanese("よろしく","よろしく");
        assertNull(swipe("aaaaaaaa",""));
    }

    @Test public void quickGlidesOfferOnlyAndNeverInsertOnRelease() throws Exception {
        glideKeys();
        mode(Settings.QWERTY_JA,"auto");
        QwertyCorrection.Match m=new QwertyCorrection.Match("とっき","といき","とくい","とき",true);
        assertArrayEquals(new String[]{"とき","とっき","といき","とくい","とい"},
                StrokeIntent.quickChoices("とい",m,null));
        assertArrayEquals(new String[]{"とい","とき","とっき","といき","とくい"},
                StrokeIntent.quickChoices("とい",m,"とい"));
        Glide.offerQuick(SegmentStrip.glideEpoch(),"",model,"とい",m,null,-1);
        TextView chip=recoveryButton("とき");
        assertEquals("",text());
        pressRecovery(chip);
        assertEquals("とき",text());
        chip.performClick();
        finishJapanese("とき","とき");
    }

    @Test public void pendingQuickGlideExpiresWhenReviewIsDisabled() throws Exception {
        glideKeys();
        QwertyCorrection.Match m=new QwertyCorrection.Match("とき",true);
        Glide.offerQuick(SegmentStrip.glideEpoch(),"",model,"とい",m,null,-1);
        TextView chip=recoveryButton("とき");
        Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_GLIDE_REVIEW,false).commit();
        chip.performClick();
        assertEquals("",text());
        Glide.offerQuick(SegmentStrip.glideEpoch(),"",model,"とい",m,null,-1);
        assertNull(field(SegmentStrip.class,"pickGlide").get(null));
    }

    @Test public void delayedGlideCannotAppendAfterTheDraftWasReplaced() throws Exception {
        glideKeys();
        int before=SegmentStrip.glideEpoch();
        assertTrue(Glide.currentDraft(before,""));
        assertFalse(Glide.currentDraft(before,"い"));
        SegmentStrip.onSentenceClosed();
        assertFalse(Glide.currentDraft(before,""));
        Glide.typePrediction("よろしい","い",model,new QwertyCorrection.Match("よろしく",true));
        assertEquals("",text());
    }

    @Test public void emptyNativeAlternativePreservesExistingKanji() throws Exception {
        glideKeys("今日も","きょうも");
        Glide.offerEmpty(SegmentStrip.glideEpoch(),"きょうも",model,
                new QwertyCorrection.Match("よろしい","よろしく",false));
        pressRecovery(recoveryButton("よろしく"));
        assertEquals("今日もよろしく",text());
    }

    @Test public void emptyNativeReadingCannotFollowEditorOrSettingChanges() throws Exception {
        glideKeys();
        QwertyCorrection.Match c=swipe("yoroshiku","");
        for(int i=0;i<5;i++) {
            ime.info=normal();
            mode(Settings.QWERTY_JA,"auto");
            Glide.offerEmpty(SegmentStrip.glideEpoch(),"",model,c);
            TextView stale=recoveryButton("よろしく");
            if (i==0) ime.info=normal();
            if (i==1) ime.info.inputType|=InputType.TYPE_TEXT_VARIATION_PASSWORD;
            if (i==2) mode(Settings.QWERTY_JA,"off");
            if (i==3) ShadowLooper.idleMainLooper(4100,java.util.concurrent.TimeUnit.MILLISECONDS);
            if (i==4) SegmentStrip.onSentenceChanged();
            stale.performClick();
            assertEquals("",text());
        }
    }

    @Test public void nextKeyDismissesBlankGestureIncludingSlowResults() throws Exception {
        glideKeys();
        QwertyCorrection.Match c=swipe("yoroshiku","");
        int epoch=SegmentStrip.glideEpoch();
        Glide.offerEmpty(epoch,"",model,c);
        TextView stale=recoveryButton("よろしく");
        key(96,520);
        assertEquals("え",text());
        stale.performClick();
        Glide.offerEmpty(epoch,"",model,c);
        assertNull(field(SegmentStrip.class,"pickGlide").get(null));
        assertEquals("え",text());
    }

    private static float[] personalPath(String keys) {
        float[] c=layout(),path=new float[keys.length()*3];
        for(int i=0;i<keys.length();i++) {
            int j=2*(keys.charAt(i)-'a');
            path[3*i]=c[j]; path[3*i+1]=c[j+1]; path[3*i+2]=i==0?0:50;
        }
        return path;
    }

    private String learnedPath(String raw) throws Exception {
        dictionarySession();
        glideKeys();
        mode(Settings.QWERTY_JA,"auto");
        float[] points=personalPath("harukazesora");
        for(int i=0;i<3;i++) {
            assertNull(Glide.localSuggestion(QwertyLearning.glideIndex(ime),points,layout(),raw));
            local.update(PersonalLexicon.word(JAPANESE,"はるかぜそら","春風空"));
        }
        dictionarySession();
        mode(Settings.QWERTY_LEARN,"read");
        String learned=Glide.localSuggestion(QwertyLearning.glideIndex(ime),points,layout(),raw);
        assertEquals("はるかぜそら",learned);
        return learned;
    }

    @Test public void frequentGlideNeedsManualSelectionEvenAfterTwoVotes() throws Exception {
        String raw="はるそら",word=learnedPath(raw);
        for(int i=0;i<2;i++)local.update(PersonalLexicon.decision(JAPANESE,raw,word,true));
        Glide.typePrediction(raw,"",model,null,word,QwertyLearning.glideGeneration());
        ShadowLooper.idleMainLooper(220,java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals(raw,text());
        assertFalse(SoftCommit.qwertyChoice().selected);
        tapVisibleForm(word);
        finishJapanese(raw,word);
        flushed();
        assertEquals(1,local.db.words());
        assertEquals(1,local.db.choices());
    }

    @Test public void learnedGlideRejectsPrivateOffAndLightModes() throws Exception {
        String word=learnedPath("はるそら");
        assertEquals(word,Glide.localSuggestion(local.index,personalPath("harukzesora"),layout(),"はるそら"));
        assertNull(Glide.localSuggestion(local.index,personalPath("aaaaaaa"),layout(),""));
        assertNull(Glide.localSuggestion(local.index,null,layout(),""));
        for(String k:new String[]{Settings.QWERTY_PERSONAL_GLIDE,"use_history_suggest",Settings.QWERTY_STRONG}) {
            Settings.prefs(ime).edit().putBoolean(k,false).commit();
            assertNull(QwertyLearning.glideIndex(ime));
            Settings.prefs(ime).edit().remove(k).commit();
        }
        Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_LITE,true).commit();
        assertNull(QwertyLearning.glideIndex(ime));
        Settings.prefs(ime).edit().remove(Settings.QWERTY_LITE).commit();
        mode(Settings.QWERTY_LEARN,"off");
        assertNull(QwertyLearning.glideIndex(ime));
        mode(Settings.QWERTY_LEARN,"learn");
        mode("history_learning_level","NO_HISTORY");
        assertNull(QwertyLearning.glideIndex(ime));
        mode("history_learning_level","DEFAULT_HISTORY");
        assertSame(local.index,QwertyLearning.glideIndex(ime));
        ime.info.imeOptions|=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
        assertNull(QwertyLearning.glideIndex(ime));
        ime.info=normal();
        ime.info.inputType|=InputType.TYPE_TEXT_VARIATION_PASSWORD;
        assertNull(QwertyLearning.glideIndex(ime));
    }

    @Test public void competingOrdinaryGlideIsVerifiedBeforeOfferingUserVocabulary() throws Exception {
        String target=learnedPath("");
        float[] path=personalPath("harukazesora");
        QwertyCorrection.Match confident=new QwertyCorrection.Match("はるぞら",true);
        assertNull(Glide.localSuggestion(local.index,path,layout(),"はるそら",confident,model));
        assertNull(Glide.localSuggestion(local.index,path,layout(),target,null,model));
        QwertyCorrection.Match ordinary=new QwertyCorrection.Match("はるかぜそら","はるぞら",false);
        assertNull(Glide.localSuggestion(local.index,path,layout(),"はるそら",ordinary,model));
        QwertyCorrection.Match other=new QwertyCorrection.Match("あかるい","みかづき",false);
        assertNull(Glide.localSuggestion(local.index,path,layout(),"",other,model));
        assertEquals(target,Glide.localSuggestion(local.index,path,layout(),"ほかのよみ",other,model));
    }

    @Test public void personalSlideDoesNotReplaceExistingChoicesOrAutoSelect() throws Exception {
        String raw="はるそら",word=learnedPath(raw);
        QwertyCorrection.Match initial=new QwertyCorrection.Match("はるぞら","はるから",true);
        Glide.typePrediction(raw,"",model,initial,word,QwertyLearning.glideGeneration());
        ShadowLooper.idleMainLooper(220,java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals(raw,text());
        QwertyInput.Choice choices=SoftCommit.qwertyChoice();
        assertEquals("はるぞら",choices.at(1));
        assertEquals("はるから",choices.at(2));
        assertEquals(word,choices.at(3));
        assertFalse(choices.selected);
        mode(Settings.QWERTY_LEARN,"off");
        assertNull(SoftCommit.qwertyChoice());
        assertFalse(SoftCommit.qwertySelect(choices,3));
        finishJapanese(raw,raw);
    }

    @Test public void revokedGlideCannotBeInsertedAfterSettingsChange() throws Exception {
        String raw="はるそら",word=learnedPath(raw);
        long old=QwertyLearning.glideGeneration();
        QwertyLearning.invalidateGlides();
        Glide.typePrediction(raw,"",model,null,word,old);
        assertEquals(raw,text());
        assertNull(SoftCommit.qwertyChoice());
    }

    @Test public void chooseLearnedGlideAfterEmptyDecodeOnlyOnce() throws Exception {
        String word=learnedPath("");
        Glide.offerEmpty(SegmentStrip.glideEpoch(),"",model,null,word,QwertyLearning.glideGeneration());
        TextView choice=recoveryButton(word);
        assertEquals("",text());
        pressRecovery(choice);
        assertEquals(word,text());
        choice.performClick();
        finishJapanese(word,word);
    }

    @Test public void eraseInvalidatesEmptyGlideBeforeTap() throws Exception {
        String word=learnedPath("");
        Glide.offerEmpty(SegmentStrip.glideEpoch(),"",model,null,word,QwertyLearning.glideGeneration());
        TextView choice=recoveryButton(word);
        QwertyLearning.invalidateGlides();
        choice.performClick();
        assertEquals("",text());
    }

    @Test public void glideSuggestionGoesThroughActualKeyAndChoiceViews() throws Exception {
        glideKeys();
        Glide.typePrediction("よろしい","",model,swipe("yoroshiku","よろしい"));
        ShadowLooper.idleMainLooper(200,java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals("よろしい",text());
        assertEquals("よろしく",SoftCommit.qwertyChoice().replacement);
        assertFalse(SoftCommit.qwertyChoice().selected);
        tapVisibleForm("よろしく");
        finishJapanese("よろしい","よろしく");
    }

    @Test public void curvedReadingRecognizedOnWorkerAndTappedOnTheStrip() throws Exception {
        glideKeys();
        mode(Settings.QWERTY_JA,"auto");
        String[] rows=GlideSamples.rows(1);
        float[] stroke=GlideSamples.stroke(1),layout=GlideSamples.layout();
        GlideAlternatives choices=new GlideAlternatives();
        QwertyCorrection.Match before=JapaneseGlide.predict(model,rows[0],rows,stroke,layout,
                RegionalJapanese.ALL,true,choices);
        assertNotNull(before);
        assertNotNull(before.alternative);
        assertNull(before.reserve);
        QwertyCorrection.Match proposal=choices.finish(rows[0],stroke,before);
        assertFalse(proposal.confident);
        assertEquals(before.value,proposal.value);
        assertEquals(before.alternative,proposal.alternative);
        assertEquals("りょうかいです",proposal.reserve);
        Glide.typePrediction(rows[0],"",model,before,null,-1,choices.suggest(rows[0],stroke,before));
        ShadowLooper.idleMainLooper(200,java.util.concurrent.TimeUnit.MILLISECONDS);
        QwertyInput.Choice visible=SoftCommit.qwertyChoice();
        assertEquals(rows[0],text());
        assertNotNull(visible);
        assertFalse(visible.selected);
        assertEquals("りょうかいです",visible.at(3));
        tapVisibleForm("りょうかいです");
        assertEquals(rows[0],text());
        finishJapanese(rows[0],"りょうかいです");
        assertFalse(SoftCommit.qwertySelect(visible,3));
    }

    @Test public void curveReviewVotesCannotSelectTheReadingAutomatically() throws Exception {
        String raw="かいひ",target="かいぎ";
        dictionarySession();
        glideKeys();
        mode(Settings.QWERTY_JA,"auto");
        mode(Settings.QWERTY_LEARN,"learn");
        for(int j=0;j<3;j++)local.update(PersonalLexicon.decision(JAPANESE,raw,target,true));
        String[] rows=GlideSamples.rows(0);
        float[] stroke=GlideSamples.stroke(0);
        GlideAlternatives options=new GlideAlternatives();
        QwertyCorrection.Match base=JapaneseGlide.predict(model,raw,rows,stroke,GlideSamples.layout(),
                RegionalJapanese.ALL,true,options);
        String suggestion=options.suggest(raw,stroke,base);
        assertEquals(target,suggestion);
        assertTrue(QwertyLearning.personalize(ime,model,JAPANESE,raw,
                new QwertyCorrection.Match(target,false),true).confident);
        Glide.typePrediction(raw,"",model,base,null,-1,suggestion);
        ShadowLooper.idleMainLooper(220,java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals(raw,text());
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        assertNotNull(c);
        assertEquals(target,c.replacement);
        assertFalse(c.selected);
        finishJapanese(raw,raw);
    }

    @Test public void curveReviewHonoursDisabledOrLightModeAfterTheWorkerFinishes() throws Exception {
        for(String setting:new String[]{Settings.QWERTY_GLIDE_REVIEW,Settings.QWERTY_LITE}) {
            connection();
            glideKeys();
            Settings.prefs(ime).edit().putBoolean(setting,setting.equals(Settings.QWERTY_LITE)).commit();
            Glide.typePrediction("かいひ","",model,null,null,-1,"かいぎ");
            ShadowLooper.idleMainLooper(220,java.util.concurrent.TimeUnit.MILLISECONDS);
            assertEquals("かいひ",text());
            assertNull(SoftCommit.qwertyChoice());
            finishJapanese("かいひ","かいひ");
            Settings.prefs(ime).edit().remove(setting).commit();
        }
    }

    @Test public void sparseSlideRequiresEvidenceAndOnlyProvidesAManualOption() {
        String[] rows=GlideSamples.rows(0);
        float[] stroke=GlideSamples.stroke(0),layout=GlideSamples.layout();
        GlideAlternatives choices=new GlideAlternatives();
        assertNull(JapaneseGlide.predict(model,rows[0],rows,stroke,layout,RegionalJapanese.ALL,true,choices));
        QwertyCorrection.Match proposal=choices.finish(rows[0],stroke,null);
        assertNotNull(proposal);
        assertEquals("かいぎ",proposal.value);
        assertFalse(proposal.confident);
        assertNull(JapaneseGlide.predict(model,rows[0],new String[]{rows[0]},stroke,layout));
        GlideAlternatives lite=new GlideAlternatives();
        JapaneseGlide.predict(model,rows[0],rows,stroke,layout,RegionalJapanese.ALL,false,lite);
        assertNull(lite.trace);
        assertNull(lite.finish(rows[0],stroke,null));
        QwertyCorrection.Match confident=new QwertyCorrection.Match("もとのよみ",true);
        assertSame(confident,choices.finish(rows[0],stroke,confident));
        assertNull(choices.finish("",stroke,null));
    }

    @Test public void skippedCornerKeepsTheFirstTwoAndCanBeTapped() throws Exception {
        glideKeys();
        mode(Settings.QWERTY_JA,"auto");
        Glide.typePrediction("おがう","",model,new QwertyCorrection.Match("おはつ","おだつ","おはよう",false));
        ShadowLooper.idleMainLooper(200,java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals("おがう",text());
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        assertNotNull(c);
        assertEquals(4,c.size());
        assertEquals("おはつ",c.at(1));
        assertEquals("おだつ",c.at(2));
        assertEquals("おはよう",c.at(3));
        assertFalse(c.selected);
        tapVisibleForm("おはよう");
        assertEquals("おがう",text());
        finishJapanese("おがう","おはよう");
        assertFalse(SoftCommit.qwertySelect(c,3));
    }

    @Test public void shortGlideLabelsPreserveLongCommittedKanji() throws Exception {
        String prefix="明日も早くから";
        String reading="あしたもはやくから";
        glideKeys(prefix,reading);
        Glide.typePrediction("おがう",reading,model,new QwertyCorrection.Match("おはつ","おだつ","おはよう",false));
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        assertEquals(4,c.size());
        assertEquals(prefix+"おはよう",c.at(3));
        assertEquals("…おはよう",c.label(3));
        tapVisibleForm(c.label(3),prefix+"おはよう");
        finishJapanese(prefix+"おがう",prefix+"おはよう");
    }

    private void typeBrief(String context) throws Exception {
        String[] rows=GlideSamples.rows(2);
        float[] path=GlideSamples.stroke(2);
        GlideAlternatives review=new GlideAlternatives();
        QwertyCorrection.Match before=JapaneseGlide.predict(model,rows[0],rows,path,
                GlideSamples.layout(),RegionalJapanese.ALL,true,review);
        String spare=review.suggest(rows[0],path,before);
        QwertyCorrection.Match ordinary=spare==null ? before : JapaneseGlide.append(rows[0],before,spare);
        BriefPaths.Plan plan=BriefPaths.plan(review.shortTrace,rows[0],path,ordinary);
        assertNotNull(plan);
        assertEquals("とき",plan.word);
        assertEquals("とき",plan.apply(rows[0],ordinary).extra);
        Glide.typePrediction(rows[0],context,model,before,null,-1,spare,plan);
        ShadowLooper.idleMainLooper(180,java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    @Test public void shortPathFifthChipAtNarrowWidthUsesFullPrefix() throws Exception {
        String prefix="今日の",context="きょうの";
        glideKeys(prefix,context);
        mode(Settings.QWERTY_JA,"auto");
        typeBrief(context);
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        assertEquals(5,c.size());
        assertFalse(c.selected);
        assertEquals("…とき",c.label(4));
        assertFalse(SoftCommit.qwertySelect(c,5));
        tapVisibleForm("…とき",prefix+"とき",320);
        assertEquals(prefix+"とい",text());
        finishJapanese(prefix+"とい",prefix+"とき");
        assertFalse(SoftCommit.qwertySelect(c,4));
    }

    @Test public void shortPathCanReturnToRawBeforeCommit() throws Exception {
        glideKeys();
        typeBrief("");
        tapVisibleForm("とき");
        tapVisibleForm("とい");
        finishJapanese("とい","とい");
    }

    @Test public void shortPathIsManualEvenWhenAutoIsOn() throws Exception {
        glideKeys();
        mode(Settings.QWERTY_JA,"auto");
        typeBrief("");
        assertFalse(SoftCommit.qwertyChoice().selected);
        finishJapanese("とい","とい");
    }

    @Test public void shortPlanCannotSurviveTurningReviewOff() throws Exception {
        glideKeys();
        Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_GLIDE_REVIEW,false).commit();
        typeBrief("");
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        assertTrue(c==null || c.size()<5);
        finishJapanese("とい","とい");
    }

    @Test public void shapeConflictCanWithdrawButCannotEnableAuto() {
        QwertyCorrection.Match base=new QwertyCorrection.Match("なつ",true);
        BriefPaths.Plan p=new BriefPaths.Plan(null,true,false);
        QwertyCorrection.Match protectedMatch=p.apply("あつ",base);
        assertFalse(protectedMatch.confident);
        assertEquals("なつ",protectedMatch.value);
        assertSame(base,new BriefPaths.Plan("いつ",false,true).apply("あつ",base));
        BriefPaths.Plan tail=new BriefPaths.Plan("いる",false,false);
        BriefPaths.Plan two=new BriefPaths.Plan("いつ",false,false,tail);
        QwertyCorrection.Match prior=new QwertyCorrection.Match("いち","いえ",false);
        QwertyCorrection.Match all=two.apply("あつ",prior);
        assertEquals("いち",all.value);
        assertEquals("いえ",all.alternative);
        assertEquals("いつ",all.reserve);
        assertEquals("いる",all.extra);
        assertFalse(all.confident);
        assertSame(all,two.apply("あつ",all));
        assertSame(base,two.apply("あつ",base));
        assertNull(two.apply("いる",prior).extra);
        assertNull(p.apply("あつ",null));
    }

    @Test public void validReadingsExplainStrokesWithASkippedTurn() {
        for (String original:new String[]{"ほうはいこう","しんかんせん","おはよう","まちあわせ","ありがとう"}) {
            String keys=RomajiDetector.lettersForReading(original,false);
            assertTrue(model.knownReading(original));
            for(int i=1;i<keys.length()-1;i++) {
                String omitted=keys.substring(0,i)+keys.substring(i+1);
                QwertyCorrection.Match result=swipe(omitted,original);
                if (result!=null) assertFalse(omitted+" "+original+" "+result.value,result.confident);
            }
        }
    }

    @Test public void glideAutoUsesLiveInputWithoutDuplicatingText() throws Exception {
        glideKeys();
        mode(Settings.QWERTY_JA,"auto");
        Glide.typePrediction("よろしい","",model,swipe("yoroshiku","よろしい"));
        assertEquals("よろしく",text());
        finishJapanese("よろしく","よろしく");
    }

    @Test public void originalGlideReadingCanBeRestoredAfterAuto() throws Exception {
        glideKeys();
        mode(Settings.QWERTY_JA,"auto");
        Glide.typePrediction("よろしい","",model,new QwertyCorrection.Match("よろしく",true));
        assertEquals("よろしく",text());
        assertEquals("よろしい",SoftCommit.qwertyChoice().replacement);
        tapVisibleForm("よろしい");
        finishJapanese("よろしく","よろしい");
    }

    @Test public void autoGlideCanUndoOnlyTheLastReadingAfterKanji() throws Exception {
        glideKeys("今日も","きょうも");
        mode(Settings.QWERTY_JA,"auto");
        Glide.typePrediction("よろしい","きょうも",model,new QwertyCorrection.Match("よろしく","よろしくね",true));
        assertEquals("今日もよろしく",text());
        assertEquals("今日もよろしい",SoftCommit.qwertyChoice().replacement);
        assertEquals("今日もよろしくね",SoftCommit.qwertyChoice().alternative);
        tapVisibleForm("今日もよろしい");
        finishJapanese("今日もよろしく","今日もよろしい");
    }

    @Test public void changingKanjiCancelsTheOldGlideAlternative() throws Exception {
        glideKeys("今日も","きょうも");
        Glide.typePrediction("よろしい","きょうも",model,new QwertyCorrection.Match("よろしく",false));
        assertEquals("今日もよろしく",SoftCommit.qwertyChoice().replacement);
        ic.setComposingText("京もよろしい",1);
        SoftCommit.qwertyReading("京もよろしい","きょうもよろしい");
        assertNull(SoftCommit.qwertyChoice());
        finishJapanese("京もよろしい","京もよろしい");
    }

    @Test public void secondGlideChoiceCommitsExactlyOnce() throws Exception {
        glideKeys();
        Glide.typePrediction("よろしい","",model,new QwertyCorrection.Match("よろしく","よろしくね",false));
        assertEquals("よろしい",text());
        assertEquals("よろしくね",SoftCommit.qwertyChoice().alternative);
        tapVisibleForm("よろしくね");
        finishJapanese("よろしい","よろしくね");
    }

    // Start at the boundary between native-model readiness and touch tracking.
    // The following MOVE, CANCEL, UP and recovered taps all use Glide.Frame.
    private final StringBuilder received = new StringBuilder();
    private void replayKeyboard() throws Exception {
        keyboard(true,false);
        ime.active = ic;
        field(Glide.class,"overlay").set(null, new Glide.Overlay(host));
        for (int i=0; i<26; i++) {
            View v = keys.getChildAt(i);
            v.setOnTouchListener((key,ev) -> {
                if (ev.getActionMasked() == MotionEvent.ACTION_UP) received.append(key.getContentDescription());
                return true;
            });
        }
    }
    private void sendSlideEvent(int action, int x, int y, long t) {
        MotionEvent ev = MotionEvent.obtain(100,t,action,x,y,0);
        try { root.dispatchTouchEvent(ev); } finally { ev.recycle(); }
    }
    // An address/search editor and a plain field that delegates completion
    // to its host must not require either delete switch or a correction model.
    private static EditorInfo searchBox() {
        EditorInfo box=normal();
        box.inputType=0x280011; // URI + NO_SUGGESTIONS, including a newer flag
        box.imeOptions=0x12000002; // GO, NO_EXTRACT_UI, NO_FULLSCREEN
        return box;
    }

    @Test public void gestureDoesNotRequirePredictionsOrEitherDeleteSwitch() throws Exception {
        replayKeyboard();
        Settings.prefs(ime).edit().putBoolean(Settings.SWIPE_DELETE,false)
                .putBoolean(Settings.FLICK_DELETE,false).commit();
        for(int type:new int[]{0x280011,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT,
                InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_FILTER,
                InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
                InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE}) {
            ime.info=searchBox();
            ime.info.inputType=type;
            assertFalse(QwertyInput.available(ime));
            assertFalse(LiveTyping.eligible(ime));
            sendSlideEvent(MotionEvent.ACTION_DOWN,55,520,100);
            assertTrue(LiveTyping.protects(ime));
            Glide.beginTrack(55,520,100);
            assertEquals(1,field(Glide.class,"state").getInt(null));
            sendSlideEvent(MotionEvent.ACTION_MOVE,155,520,159);
            assertEquals(2,field(Glide.class,"state").getInt(null));
            assertFalse(LiveTyping.active(ime));
            sendSlideEvent(MotionEvent.ACTION_CANCEL,155,520,200);
            assertEquals("",received.toString());
            assertNull(SoftCommit.qwertyChoice());
        }
        field(QwertyInput.class,"model").set(null,null);
        queueSlip();finishSlip();
        assertEquals("w",received.toString());
    }

    @Test public void addressBarDrawsPathOnlyWhenGboardTrailEnabled() throws Exception {
        replayKeyboard();
        ime.info=searchBox();
        android.content.SharedPreferences prefs=host.createDeviceProtectedStorageContext()
                .getSharedPreferences(host.getPackageName()+"_preferences",0);
        final int[] paths={0};
        android.graphics.Canvas canvas=new android.graphics.Canvas(){
            @Override public void drawPath(android.graphics.Path path, android.graphics.Paint paint){
                paths[0]++;
                assertTrue("positive stroke",paint.getStrokeWidth()>0);
                assertTrue("visible stroke",(paint.getColor()>>>24)>0);
            }
        };
        Glide.Overlay overlay=(Glide.Overlay)field(Glide.class,"overlay").get(null);
        try {
            for(boolean visible:new boolean[]{false,true}){
                prefs.edit().putBoolean("pref_gesture_preview_trail",visible).commit();
                long t=android.os.SystemClock.uptimeMillis();
                sendSlideEvent(MotionEvent.ACTION_DOWN,55,520,t);
                Glide.beginTrack(55,520,t);
                sendSlideEvent(MotionEvent.ACTION_MOVE,155,520,t+60);
                try {
                    assertEquals("tracking",2,field(Glide.class,"state").getInt(null));
                    assertEquals("trail setting",visible,field(Glide.class,"trailOn").getBoolean(null));
                    paths[0]=0;
                    overlay.onDraw(canvas);
                    assertEquals("paths drawn",visible?1:0,paths[0]);
                } finally {
                    sendSlideEvent(MotionEvent.ACTION_CANCEL,155,520,t+70);
                }
            }
        } finally {
            prefs.edit().remove("pref_gesture_preview_trail").commit();
        }
    }

    @Test public void addressBarRespectsGlideOffAndRejectsChangedField() throws Exception {
        replayKeyboard();
        ime.info=searchBox();
        mode(Settings.GLIDE_MODE,"off");
        sendSlideEvent(MotionEvent.ACTION_DOWN,55,520,100);
        Glide.beginTrack(55,520,100);
        assertNull(field(Glide.class,"gesture").get(null));
        sendSlideEvent(MotionEvent.ACTION_CANCEL,55,520,122);
        mode(Settings.GLIDE_MODE,"on");
        queueSlip();ime.info.fieldId++;finishSlip();
        assertEquals("",received.toString());
        queueSlip();ime.info.inputType=InputType.TYPE_CLASS_TEXT;finishSlip();
        assertEquals("",received.toString());
    }

    @Test public void restrictedEditorsNeverStartTrackingOrTiming() throws Exception {
        replayKeyboard();
        mode(Settings.GLIDE_MODE,"on");
        for(int variation:new int[]{InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
                0}){
            ime.info=searchBox();
            if(variation==0)ime.info.imeOptions|=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
            else ime.info.inputType=InputType.TYPE_CLASS_TEXT|variation;
            sendSlideEvent(MotionEvent.ACTION_DOWN,55,520,100);
            Glide.beginTrack(55,520,100);
            assertNull(field(Glide.class,"gesture").get(null));
            assertFalse(LiveTyping.active(ime));
            sendSlideEvent(MotionEvent.ACTION_CANCEL,55,520,122);
        }
    }

    @Test public void twelveKeySearchUsesOnlyManualBuiltInChoices() throws Exception {
        dictionarySession();
        flickBoard(true);
        ime.info=searchBox();
        Settings.prefs(ime).edit().putBoolean(Settings.FLICK_TRACE,true)
                .putBoolean(Settings.SWIPE_DELETE,false).putBoolean(Settings.FLICK_DELETE,false).commit();
        assertNull(QwertyLearning.flickIndex(ime));
        traceWord("ありがとう",MotionEvent.ACTION_UP);
        assertEquals("",text());
        assertTrue(traceButton("ありがとう").performClick());
        assertEquals("ありがとう",text());
        flushed();
        assertEquals(0,local.db.words()+local.db.choices());
    }

    private void startSlip() throws Exception {
        sendSlideEvent(MotionEvent.ACTION_DOWN,55,520,100);
        Glide.beginTrack(55,520,100);
        sendSlideEvent(MotionEvent.ACTION_MOVE,81,520,170);
        assertEquals(2,field(Glide.class,"state").getInt(null));
    }
    private void queueSlip() throws Exception {
        startSlip();
        sendSlideEvent(MotionEvent.ACTION_UP,82,520,198);
        assertEquals("",received.toString());
    }
    private void finishSlip() {
        ShadowLooper.idleMainLooper(120,java.util.concurrent.TimeUnit.MILLISECONDS);
    }
    @Test public void movingAcrossBoundaryRestoresJustTheOriginalKey() throws Exception {
        replayKeyboard();
        queueSlip();
        finishSlip();
        assertEquals("w",received.toString());
        assertNull(field(Glide.class,"gesture").get(null));
    }
    @Test public void changedConnectionDiscardsRecoveredKeyEvenWithSameEditorInfo() throws Exception {
        replayKeyboard();
        startSlip();
        ime.active = new BaseInputConnection(new View(ime),true);
        sendSlideEvent(MotionEvent.ACTION_UP,82,520,198);
        finishSlip();
        assertEquals("",received.toString());
    }
    @Test public void passwordAndNoLearningBothBlockAlreadyQueuedTaps() throws Exception {
        replayKeyboard();
        queueSlip();
        ime.info.inputType |= InputType.TYPE_TEXT_VARIATION_PASSWORD;
        finishSlip();
        assertEquals("",received.toString());
        ime.info = normal();
        queueSlip();
        ime.info.imeOptions |= EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
        finishSlip();
        assertEquals("",received.toString());
    }
    @Test public void newFieldOrKeyLayoutRejectsQueuedTap() throws Exception {
        replayKeyboard();
        queueSlip();
        ime.info = normal();
        finishSlip();
        assertEquals("",received.toString());
        queueSlip();
        keys.getChildAt(1).offsetLeftAndRight(39);
        finishSlip();
        assertEquals("",received.toString());
    }

    private void addSecondFinger() {
        MotionEvent.PointerProperties[] pp = new MotionEvent.PointerProperties[2];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[2];
        for(int i=0;i<2;i++) {
            pp[i] = new MotionEvent.PointerProperties();
            pp[i].id = i;
            pp[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = i==0 ? 81 : 135;
            coords[i].y = 520;
            coords[i].pressure = coords[i].size = 1;
        }
        for(int action:new int[]{MotionEvent.ACTION_POINTER_DOWN,MotionEvent.ACTION_POINTER_UP}) {
            MotionEvent event = MotionEvent.obtain(100,action==MotionEvent.ACTION_POINTER_DOWN?175:189,
                    action | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),2,pp,coords,
                    0,0,1,1,0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0);
            try { root.dispatchTouchEvent(event); } finally { event.recycle(); }
        }
        sendSlideEvent(MotionEvent.ACTION_UP,82,520,198);
    }
    @Test public void overlappingThumbsRecoverBothDownKeysInOrder() throws Exception {
        replayKeyboard();
        startSlip();
        addSecondFinger();
        finishSlip();
        assertEquals("wr",received.toString());
    }
    @Test public void fieldChangedByFirstThumbDiscardsSecond() throws Exception {
        replayKeyboard();
        keys.getChildAt(1).setOnTouchListener((v,ev) -> {
            if (ev.getActionMasked()==MotionEvent.ACTION_UP) {
                received.append('w');
                ime.info=normal();
            }
            return true;
        });
        startSlip();
        addSecondFinger();
        finishSlip();
        assertEquals("w",received.toString());
    }
    @Test public void slowReleaseDriftStillRestoresTheHeldKey() throws Exception {
        replayKeyboard();
        sendSlideEvent(MotionEvent.ACTION_DOWN,55,520,100);
        Glide.beginTrack(55,520,100);
        sendSlideEvent(MotionEvent.ACTION_MOVE,57,525,245);
        sendSlideEvent(MotionEvent.ACTION_MOVE,81,521,324);
        sendSlideEvent(MotionEvent.ACTION_UP,82,520,342);
        finishSlip();
        assertEquals("w",received.toString());
    }
    @Test public void sparseCurveNeedsEvidenceBeyondSmallStraightSlip() {
        java.util.List<float[]> path=java.util.Arrays.asList(new float[]{0,0,0},new float[]{55,43,42},
                new float[]{110,36,98});
        assertFalse(StrokeIntent.swipe(path,98,39,48));
        path=java.util.Arrays.asList(new float[]{0,0,0},new float[]{28,23,22},
                new float[]{55,43,42},new float[]{110,36,98});
        assertEquals(StrokeIntent.OFFER,StrokeIntent.classify(path,98,39,48));
        assertEquals(StrokeIntent.SEND,StrokeIntent.classify(path,198,39,48));
        assertTrue(StrokeIntent.swipe(path,98,39,48));
        assertFalse(StrokeIntent.swipe(path,41,39,48));
        assertFalse(StrokeIntent.swipe(java.util.Arrays.asList(new float[]{0,0,0},
                new float[]{30,13,50},new float[]{60,14,120}),120,39,48));
        assertTrue(StrokeIntent.swipe(java.util.Arrays.asList(new float[]{0,0,0},
                new float[]{0,-27,81},new float[]{0,-48,185}),185,39,48));
        assertFalse(StrokeIntent.swipe(java.util.Arrays.asList(new float[]{0,0,0},
                new float[]{0,-3,130},new float[]{4,-31,198}),198,39,48));
    }

    @Test public void fastGlideNeedsEnoughMovementToRuleOutTapJitter() {
        java.util.List<float[]> path=java.util.Arrays.asList(new float[]{0,0},new float[]{42,35},
                new float[]{142,48},new float[]{165,18});
        assertTrue(StrokeIntent.swipe(path,110,39,48));
        assertFalse(StrokeIntent.swipe(path,35,39,48));
        assertFalse(StrokeIntent.swipe(java.util.Arrays.asList(new float[]{0,0},new float[]{4,3},
                new float[]{16,7},new float[]{29,8}),140,39,48));
        assertFalse(StrokeIntent.swipe(java.util.Collections.emptyList(),100,39,48));
    }

    @Test public void glideRespectsOffAndSensitiveEditors() throws Exception {
        glideKeys();
        mode(Settings.QWERTY_JA,"off");
        assertNull(QwertyInput.predictor(ime));
        Glide.typePrediction("よろしい","",model,swipe("yoroshiku","よろしい"));
        assertEquals("よろしい",text());
        assertNull(SoftCommit.qwertyChoice());
        mode(Settings.QWERTY_JA,"auto");
        ime.info.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;
        assertNull(QwertyInput.predictor(ime));
    }

    @Test public void glideSettingFollowsSystemOrOverridesIt() {
        assertTrue(Glide.glideEnabled(ime,true));
        assertFalse(Glide.glideEnabled(ime,false));
        mode(Settings.GLIDE_MODE,"on");
        assertTrue(Glide.glideEnabled(ime,false));
        mode(Settings.GLIDE_MODE,"off");
        assertFalse(Glide.glideEnabled(ime,true));
    }

    @Test public void manyOmittedVowelsAndConsistentDirectionAreSuggestions() {
        for (String[] pair:new String[][] {{"ARGTU","ありがとう"},{"ONEGISMS","おねがいします"},
                {"YPRPSJOLU","よろしく"}}) {
            QwertyCorrection.Match m=model.suggest(JAPANESE,japaneseDraft(pair[0],true));
            assertNotNull(pair[0],m);
            assertEquals(pair[0],pair[1],m.value);
            assertFalse(m.confident);
        }
    }

    private String numericTaps(String keysPressed) throws Exception {
        StringBuilder input=new StringBuilder();
        for (char c:keysPressed.toCharArray()) {
            int offset="qwertyuiopasdfghjklzxcvbnm".indexOf(c);
            if (offset<0) offset=28+KeyErrors.NUMBERS.indexOf(c);
            View v=keys.getChildAt(offset);
            key(v.getLeft()+v.getWidth()/2,v.getTop()+v.getHeight()/2);
            ic.setComposingText(japaneseDraft(input.append(c).toString(),true),1);
            ShadowLooper.idleMainLooper(70,java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        return japaneseDraft(input.toString(),true);
    }

    @Test public void numberAndFurtherErrorsReachAllThreeManualSlots() throws Exception {
        keyboard(true,false,true);
        mode(Settings.QWERTY_JA,"auto");
        mode(Settings.QWERTY_DEEP,"on");
        Field weights=field(QwertyInput.class,"large");
        Object previous=weights.get(null);
        try {
            weights.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            for (String[] pair:new String[][] {{"6akaytsuku","たかくつく","1"},
                    {"tagayy8","いたがゆい","2"},{"jouh9uho","じょうほうほご","3"}}) {
                for(boolean choose:new boolean[]{false,true}) {
                    connection();
                    String draft=numericTaps(pair[0]);
                    finishExtra();
                    assertEquals(draft,text());
                    QwertyInput.Choice c=SoftCommit.qwertyChoice();
                    assertNotNull(pair[0],c);
                    assertFalse(c.selected);
                    assertEquals(pair[0],pair[1],c.at(Integer.parseInt(pair[2])));
                    if(choose)tapVisibleForm(pair[1]);
                    finishJapanese(draft,choose?pair[1]:draft);
                }
            }
        } finally { weights.set(null,previous); }
    }

    @Test public void numberRecoveryStopsOnLateOptOutAndNeverChangesDigitsByItself() throws Exception {
        keyboard(true,false,true);
        mode(Settings.QWERTY_JA,"auto");
        mode(Settings.QWERTY_DEEP,"on");
        Field weights=field(QwertyInput.class,"large");
        Object previous=weights.get(null);
        try {
            weights.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            String draft=numericTaps("6akaytsuku");
            finishExtra();
            assertNotNull(SoftCommit.qwertyChoice());
            assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),1));
            Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_NUMBERS,false).commit();
            finishJapanese(draft,draft);
            for(String setting:new String[]{Settings.QWERTY_NUMBERS,Settings.QWERTY_NET,
                    Settings.QWERTY_LITE,Settings.QWERTY_DEEP}) {
                connection();
                Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_NUMBERS,true)
                        .putBoolean(Settings.QWERTY_NET,true).putBoolean(Settings.QWERTY_LITE,false)
                        .putString(Settings.QWERTY_DEEP,"on").commit();
                if(setting.equals(Settings.QWERTY_DEEP))mode(setting,"off");
                else Settings.prefs(ime).edit().putBoolean(setting,setting.equals(Settings.QWERTY_LITE)).commit();
                draft=numericTaps("6akaytsuku");
                finishExtra();
                QwertyInput.Choice c=SoftCommit.qwertyChoice();
                assertTrue(setting,c==null || !c.selected && !"たかくつく".equals(c.replacement) &&
                        !"たかくつく".equals(c.alternative) && !"たかくつく".equals(c.reserve));
                finishJapanese(draft,draft);
            }
        } finally { weights.set(null,previous); }
    }

    @Test public void strongNumberChoiceIsPreviewedAndOtherReadingsRemainSelectable() {
        NeuralCorrection second=new NeuralCorrection(RomanLargeWeights.NETWORK);
        String raw=japaneseDraft("popp7nto",true);
        java.util.ArrayList<QwertyCorrection.Match> updates=new java.util.ArrayList<>();
        QwertyCorrection.Match result=model.enrich(raw,null,null,RegionalJapanese.ALL,false,null,
                second,()->false,updates::add);
        assertFalse(updates.isEmpty());
        assertEquals("ぽっぷひんと",updates.get(0).value);
        assertFalse(updates.get(0).confident);
        assertEquals(updates.get(0).value,result.value);
        assertEquals("ぽいんと",result.alternative);
        assertFalse(result.confident);
        updates.clear();
        assertNull(model.enrich(raw,null,null,RegionalJapanese.ALL,false,null,second,()->true,updates::add));
        assertTrue(updates.isEmpty());
        model.enrich(raw,null,null,RegionalJapanese.ALL,false,null,second,()->!updates.isEmpty(),updates::add);
        assertEquals(1,updates.size());
        assertEquals("ぽっぷひんと",updates.get(0).value);
    }

    @Test public void ordinalWordsAreProtectedEvenWhenTheModelRecognizesAnotherWord() {
        for(String s:new String[]{"だい3しょう","だい３しょうから","だい9い","だい３ごう","だい1もんです",
                "だい5わ","だい４ぶ","だい8せつ","だい２しあい","だい1まく","だい6へんまで"}) {
            assertTrue(s,KeyErrors.countExpression(s));
            assertNull(s,KeyErrors.mixedKeys(s,true,false));
            assertNull(s,model.suggest(JAPANESE,s));
        }
    }

    @Test public void fiveOnTheNumberRowIsIncludedButOnlyOnRequest() throws Exception {
        keyboard(true,false,true);
        mode(Settings.QWERTY_JA,"auto");
        for (boolean choose : new boolean[]{false,true}) {
            connection();
            numericTaps("ariga5u");
            assertEquals("ありが5う",text());
            assertFalse(SoftCommit.qwertyChoice().selected);
            assertEquals("ありがとう",SoftCommit.qwertyChoice().replacement);
            if (choose) tapVisibleForm("ありがとう");
            finishJapanese("ありが5う",choose ? "ありがとう" : "ありが5う");
        }
    }

    @Test public void lastTapOnANumberAndLateOptOut() throws Exception {
        keyboard(false,false,true);
        mode(Settings.QWERTY_EN,"auto");
        key(39*8+19,473);
        ic.setComposingText("hell9",1);
        assertEquals("hello",SoftCommit.qwertyChoice().replacement);
        assertFalse(SoftCommit.qwertyChoice().selected);
        SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),true);
        Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_NUMBERS,false).commit();
        space("hell9");
        assertEquals("hell9 ",text());
        connection();
        type(JAPANESE,"ありが５う");
        assertNull(SoftCommit.qwertyChoice());
        type(ENGLISH,"wrold");
        assertEquals("world",SoftCommit.qwertyChoice().replacement);
    }

    @Test public void numbersAreOnlyOfferedInPlausibleWords() {
        for(String s:new String[]{"ありが５う","ありが5おう","ありが４おう","ありがｔ９う"}) {
            QwertyCorrection.Match m=model.suggest(JAPANESE,s);
            assertNotNull(s,m);
            assertEquals(s,"ありがとう",m.value);
            assertFalse(m.confident);
        }
        assertEquals("今日もありがとう",model.suggest(JAPANESE,"今日もありが５う").value);
        assertEquals("おはよう",model.suggest(JAPANESE,"おは6う").value);
        assertEquals("Hello",model.suggest(ENGLISH,"H３llo").value);
        for(String s:new String[]{"2026","１２３４","11月12日","電話03","りんご5こ","2じかん","1,000円",
                "￥５００","Pixel10Pro","OAuth2","WiFi6","Android17","v1.0","Kotlin2","3D","2FA",
                "2026-12-28","12:40","ありがとう2","user5@example.org","https://w9rld","a1b2"}) {
            assertNull(s,model.suggest(JAPANESE,s));
            assertNull(s,model.suggest(ENGLISH,s));
        }
    }

    @Test public void commitLearnsUnknownWordAndNumberNearbyAcrossReload() throws Exception {
        dictionarySession();
        assertNull(model.suggest(JAPANESE,"みずたまねき"));
        type(JAPANESE,"みずたまねこ");
        space("みずたまねこ");
        dictionarySession();
        assertEquals(1,local.index.size());
        assertEquals(0,local.index.preferences());
        for (String s:new String[]{"みずたまねき","みずたまね９"}) {
            connection();
            mode(Settings.QWERTY_JA,"auto");
            type(JAPANESE,s);
            assertEquals("みずたまねこ",SoftCommit.qwertyChoice().replacement);
            assertFalse(SoftCommit.qwertyChoice().selected);
            assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),1));
            space(s);
            assertEquals("みずたまねこ　",text());
            flushed();
        }
        assertEquals(1,local.index.size());
        assertEquals(2,local.index.preferences());
        connection();
        type(JAPANESE,"みずたまね９");
        assertFalse(SoftCommit.qwertyChoice().selected);
    }

    @Test public void actualChipLearnsSpellingAndVetoWithoutSelfTraining() throws Exception {
        dictionarySession();
        keyboard(true,false);
        for(int t=0;t<2;t++) {
            connection();
            String draft=japaneseTaps("KONNIRIJA",true);
            if (t==1) assertEquals("こんにちわ",SoftCommit.qwertyChoice().replacement);
            tapVisibleForm("こんにちわ");
            finishJapanese(draft,"こんにちわ");
            flushed();
        }
        dictionarySession();
        mode(Settings.QWERTY_JA,"auto");
        connection();
        String draft=japaneseTaps("KONNIRIJA",true);
        assertTrue(SoftCommit.qwertyChoice().selected);
        finishJapanese(draft,"こんにちわ");
        connection();
        draft=japaneseTaps("KONNIRIJA",true);
        assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),0));
        finishJapanese(draft,draft);
        dictionarySession();
        connection();
        draft=japaneseTaps("KONNIRIJA",true);
        assertFalse(SoftCommit.qwertyChoice().selected);
        finishJapanese(draft,draft);
        assertEquals(1,local.index.preferences());
    }

    @Test public void noPreferenceFromAutoOrHostReplacement() throws Exception {
        dictionarySession();
        mode(Settings.QWERTY_JA,"auto");
        type(JAPANESE,"ありgとう");
        space("ありgとう");
        assertEquals("ありがとう　",text());
        connection();
        type(JAPANESE,"こんにりじゃ");
        assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),1));
        ic.commitText("今日は",1);
        assertEquals("今日は",text());
        flushed();
        assertEquals(0,local.index.size());
        assertEquals(0,local.index.preferences());
    }

    @Test public void conversionSegmentsLearnSeparatelyAndRestoreKanji() throws Exception {
        dictionarySession();
        String s="春風空青空";
        type(JAPANESE,s);
        SoftCommit.qwertySegments(s,"はるかぜそらあおぞら",java.util.Arrays.asList(
                new String[]{"春風空","はるかぜそら","0"},new String[]{"青空","あおぞら","0"}),true);
        space(s);
        flushed();
        assertEquals(2,local.index.size());
        connection();
        type(JAPANESE,"はるかぜそs");
        assertEquals("春風空",SoftCommit.qwertyChoice().replacement);
    }

    @Test public void pausedLearningReadsWithoutWritingAndOffHides() throws Exception {
        dictionarySession();
        type(ENGLISH,"zorblight");
        space("zorblight");
        flushed();
        assertEquals(1,local.index.size());
        for (String key:new String[]{Settings.QWERTY_LEARN,"history_learning_level"}) {
            mode(key,key.equals(Settings.QWERTY_LEARN) ? "read" : "READ_ONLY");
            connection();
            type(ENGLISH,"zorbliht");
            assertEquals("zorblight",SoftCommit.qwertyChoice().replacement);
            type(ENGLISH,"different");
            space("different");
            flushed();
            assertEquals(1,local.index.size());
            mode(key,key.equals(Settings.QWERTY_LEARN) ? "off" : "NO_HISTORY");
            connection();
            type(ENGLISH,"zorbliht");
            assertNull(SoftCommit.qwertyChoice());
            type(ENGLISH,"spelling");
            space("spelling");
            flushed();
            assertEquals(1,local.index.size());
            Settings.prefs(ime).edit().remove(key).commit();
        }
    }

    @Test public void onlyCommitFromAnEligibleKeyboardCompositionCanTeach() throws Exception {
        dictionarySession();
        ic.commitText("pasted",1);
        connection();
        ic.setComposingText("unarmed",1);
        ic.commitText("unarmed",1);
        connection();
        type(ENGLISH,"blurred");
        ic.finishComposingText();
        connection();
        type(ENGLISH,"replaced");
        ime.info=normal();
        space("replaced");
        for (int type:new int[]{InputType.TYPE_CLASS_NUMBER,InputType.TYPE_CLASS_PHONE,
                InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
                InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI,
                InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS}) {
            connection();
            ime.info.inputType=type;
            type(ENGLISH,"synthetic");
            space("synthetic");
        }
        connection();
        ime.info=normal();
        ime.info.imeOptions=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
        type(JAPANESE,"あおぞら");
        space("あおぞら");
        ime.info=normal();
        for(String s:new String[]{"123456","a1b2","test@example.com","foo.bar","two words","test@","a_b"}) {
            connection();
            type(ENGLISH,s);
            space(s);
        }
        flushed();
        assertEquals(0,local.index.size());
        assertEquals(0,local.index.preferences());
    }

    @Test public void failedEditorCommitDoesNotTeach() throws Exception {
        dictionarySession();
        editor=new BaseInputConnection(new View(ime),true) {
            int calls=0;
            @Override public boolean commitText(CharSequence text,int position) {
                return ++calls==1 && super.commitText(text,position);
            }
        };
        ic=SoftCommit.wrap(editor);
        SoftCommit.fixSelection(0,0,0,0,-1,-1);
        type(ENGLISH,"wrold");
        assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),1));
        space("wrold");
        flushed();
        assertEquals(0,local.index.preferences());
        assertEquals(0,local.index.size());
    }

    @Test public void incompleteWordsAreNotTruncatedOrChangedEvenInAutoMode() {
        mode(Settings.QWERTY_JA,"auto");
        for (String s:new String[]{"ていしゅつb","ていしゅつｂ","まちまし","おくりまし",
                "きょうしつk","よろしくおねがいしまし","きょうろよう","のいつける","まちじゅあす",
                "んいつける","はなはあずかしい","jかなしい","ｊかなしい","kありがとう","sたのしい"}) {
            connection();
            type(JAPANESE,s);
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            assertTrue(s,c==null || !c.selected);
            space(s);
            assertEquals(s,text().substring(0,text().length()-1));
        }
    }

    @Test public void candidateSearchMatchesOriginalKanaParser() {
        RomajiDetector converter=new RomajiDetector();
        java.util.Random rng=new java.util.Random(476093);
        for (int i=0;i<41000;i++) {
            StringBuilder input=new StringBuilder();
            if (i<17576) {
                int x=i;
                for(int j=0;j<3;j++,x/=26) input.append((char)('a'+x%26));
            } else {
                int size=1+rng.nextInt(28);
                String alphabet="aaeeiiuuooannnyywwkstthcghmbpdrfjzxlv";
                for(int j=0;j<size;j++) input.append(alphabet.charAt(rng.nextInt(alphabet.length())));
            }
            String s=input.toString();
            RomajiDetector.RomajiAnalysis word=converter.analyzeWord(s);
            String kana=word.isValid && word.partial.isEmpty() ? word.kana : converter.convertLenient(s,true);
            for(int j=0;j<kana.length();j++) if (kana.charAt(j)<'ぁ'||kana.charAt(j)>'ゖ') {
                kana=null;
                break;
            }
            assertEquals(s,kana,converter.candidateKana(s));
        }
    }

    @Test public void naturalEndingsAndCountersNeedNoOfferEvenWithNeuralEnhancement() {
        mode(Settings.QWERTY_JA,"auto");
        for (String s:new String[]{"まちません","はいりましょう","はじめたい","たべました","はなしから",
                "きょう5","あした９","1にち","3いんち","2かいめ","あさ5じ","りんご５こ","3ねんまで",
                "１にんずつ","2ふん","3ほん","4がつ","7じはん","はなしだよ","わたしなら"}) {
            connection();
            assertNull(s,model.suggest(JAPANESE,s));
            type(JAPANESE,s);
            assertNull(s,SoftCommit.qwertyChoice());
            space(s);
            // The existing IME uses a narrow space after ASCII, wide after kana.
            assertEquals(s+(s.charAt(s.length()-1)<128 ? " " : "　"),text());
        }
        for(String[] pair:new String[][]{{"あかる8","あかるい"},{"ありが５う","ありがとう"},
                {"でs7か","ですか"},{"ぎj7つ","ぎじゅつ"}}) {
            QwertyCorrection.Match m=model.suggest(JAPANESE,pair[0]);
            assertNotNull(pair[0],m);
            assertEquals(pair[0],pair[1],m.value);
            assertFalse(m.confident);
        }
    }

    @Test public void correctedLastSegmentsLearnOnlyTheChosenWord() throws Exception {
        dictionarySession();
        String display="今日もありが5う";
        type(JAPANESE,display);
        SoftCommit.qwertySegments(display,"きょうもありが5う",java.util.Arrays.asList(
                new String[]{"今日も","きょうも","0"},new String[]{"ありが","ありが","0"},
                new String[]{"5う","5う","0"}),false);
        assertEquals("今日もありがとう",SoftCommit.qwertyChoice().replacement);
        assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),1));
        space(display);
        assertEquals("今日もありがとう　",text());
        dictionarySession();
        assertEquals(1,local.db.words());
        assertEquals(1,local.db.choices());
        assertTrue(local.index.decided(JAPANESE,"ariga5u"));
        assertFalse(local.index.decided(JAPANESE,"kyoumoariga5u"));
    }

    @Test public void liveConverterCanSplitOneMisspellingBeforeExplicitCorrection() throws Exception {
        dictionarySession();
        String raw="こんにりじゃ";
        type(JAPANESE,raw);
        SoftCommit.qwertySegments(raw,raw,java.util.Arrays.asList(
                new String[]{"こんに","こんに","0"},new String[]{"りじゃ","りじゃ","0"}),false);
        assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),1));
        space(raw);
        flushed();
        assertEquals(1,local.db.words());
        assertTrue(local.index.decided(JAPANESE,PersonalLexicon.trigger(JAPANESE,raw)));
    }

    @Test public void neuralUnknownReadingInCandidateBarRequiresSelection() throws Exception {
        assertFalse(model.knownReading("あおぞらでんしゃ"));
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"auto");
        // The simulated looper advances 100 ms per key. Hold the worker
        // until the immediate candidate bar is checked, independent of CPU speed.
        java.util.concurrent.CountDownLatch hold=new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch active=new java.util.concurrent.CountDownLatch(1);
        finishExtra();
        extraQueue().execute(()->{
            active.countDown();
            try { hold.await(10,java.util.concurrent.TimeUnit.SECONDS); }
            catch(InterruptedException stopped) { Thread.currentThread().interrupt(); }
        });
        String raw;
        try {
            assertTrue(active.await(5,java.util.concurrent.TimeUnit.SECONDS));
            raw=japaneseTaps("AOZORADRNSHA",true);
            assertNull(SoftCommit.qwertyChoice());
        } finally { hold.countDown(); }
        finishExtra();
        assertNull(model.suggest(JAPANESE,raw,true,false,null));
        assertEquals("あおぞらでんしゃ",SoftCommit.qwertyChoice().replacement);
        assertFalse(SoftCommit.qwertyChoice().selected);
        finishJapanese(raw,raw);
        connection();
        raw=japaneseTaps("AOZORADRNSHA",true);
        finishExtra();
        tapVisibleForm("あおぞらでんしゃ");
        finishJapanese(raw,"あおぞらでんしゃ");
        connection();
        Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_NET,false).commit();
        raw=japaneseTaps("AOZORADRNSHA",true);
        assertNull(SoftCommit.qwertyChoice());
        finishJapanese(raw,raw);
    }

    @Test public void modelAddsMissingAndAdjacentKeysWithoutAutomaticEdits() {
        assertFalse(model.suggest(JAPANESE,"りぃうかい").confident);
        for(String[] pair:new String[][]{{"せんtくもんp","せんたくもの"},
                {"しょんkんせん","しんかんせん"},{"なつまtsり","なつまつり"},
                {"ひこうきgも","ひこうきぐも"},{"hpしぞらさんぽ","ほしぞらさんぽ"}}) {
            assertNull(pair[0],model.suggest(JAPANESE,pair[0],true,false,null));
            QwertyCorrection.Match m=model.suggest(JAPANESE,pair[0]);
            assertNotNull(pair[0],m);
            assertFalse(m.confident);
            assertEquals(pair[0],pair[1],m.value);
            assertNull(pair[1],model.suggest(JAPANESE,pair[1]));
        }
    }

    @Test public void personalModelUsesExplicitChoicesAcrossWordsAndForgetsVetoedEvidence() throws Exception {
        dictionarySession();
        for(String[] p:new String[][]{{"みずたまねき","みずたまねこ"},{"あおいねき","あおいねこ"}})
            local.update(PersonalLexicon.decision(JAPANESE,p[0],p[1],false));
        float[] learned=QwertyLearning.bias(ime);
        // The new student knows the old example even without a bias. Check
        // transfer on a different word with no overlap in the saved decisions.
        assertNull(model.suggest(JAPANESE,"あきばき",true,true,null,true));
        QwertyCorrection.Match transfer=model.suggest(JAPANESE,"あきばき",true,true,learned,true);
        assertNotNull(transfer);
        assertEquals("あきばこ",transfer.value);
        assertFalse(transfer.confident);
        int cell=26*('i'-'a')+'o'-'a';
        assertTrue(learned[cell]>0 && learned[cell]<=1.75f);
        assertEquals(0,learned[26*('o'-'a')+'i'-'a'],0);
        dictionarySession();
        assertArrayEquals(learned,QwertyLearning.bias(ime),0f);
        assertEquals(2,local.db.choices());
        mode(Settings.QWERTY_LEARN,"off");
        assertNull(QwertyLearning.bias(ime));
        mode(Settings.QWERTY_LEARN,"learn");
        local.update(PersonalLexicon.decision(JAPANESE,"あおいねき","",false));
        assertNull(QwertyLearning.bias(ime));
        assertTrue(learned[cell]>0);
        assertNull(model.suggest(JAPANESE,"あきばき",true,true,QwertyLearning.bias(ime),true));
        for(int i=0;i<2;i++) {
            local.update(PersonalLexicon.decision(JAPANESE,"あおいねき","あおいねこ",true));
            local.update(PersonalLexicon.decision(JAPANESE,"ありが5おう","ありがとう",false));
        }
        float[] after=QwertyLearning.bias(ime);
        assertEquals(0f,after[cell],0);
        assertTrue(after[RomanNet.ALPHABET.indexOf('5')*26+'t'-'a']>0);
    }

    private void habitTrial(String keys,String word,boolean expected,boolean choose) throws Exception {
        connection();
        String shown=edgeTaps(true,keys,"......................".substring(0,keys.length()));
        finishExtra();
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        boolean offered=c!=null && (word.equals(c.replacement) || word.equals(c.alternative) || word.equals(c.reserve) || word.equals(c.extra));
        assertEquals(keys+" "+shown+" -> "+(c==null?"none":c.replacement+"/"+c.alternative+"/"+c.reserve+"/"+c.extra),
                expected,offered);
        if(c!=null)assertFalse(keys,c.selected);
        if(choose)tapVisibleForm(word);
        assertEquals(shown,text());
        finishJapanese(shown,choose?word:shown);
        flushed();
    }

    @Test public void transferGapsAndSwapsAcrossWordsOnlyAfterTwoDifferentChoices() throws Exception {
        Field weights=field(QwertyInput.class,"large");
        Object prior=weights.get(null);
        try {
            weights.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            dictionarySession();
            keyboard(true,false);
            mode(Settings.QWERTY_JA,"auto");
            mode(Settings.QWERTY_DEEP,"on");
            mode(Settings.QWERTY_LEARN,"learn");
            habitTrial("skenti","せけんてい",false,false);
            habitTrial("sntakuki","せんたくき",true,true);
            assertFalse(TapPatterns.active(local.index.bias()));
            habitTrial("snpuuki","せんぷうき",true,true);
            assertTrue(TapPatterns.active(local.index.bias()));
            habitTrial("ahrniku","はらにく",false,false);
            habitTrial("ahnamizu","はなみず",true,true);
            habitTrial("ahrukaze","はるかぜ",true,true);
            dictionarySession();
            mode(Settings.QWERTY_LEARN,"off");
            habitTrial("skenti","せけんてい",false,false);
            habitTrial("ahrniku","はらにく",false,false);
            mode(Settings.QWERTY_LEARN,"read");
            int words=local.db.words(),votes=local.db.choices();
            habitTrial("skenti","せけんてい",true,false);
            habitTrial("skenti","せけんてい",true,true);
            habitTrial("ahrniku","はらにく",true,false);
            habitTrial("ahrniku","はらにく",true,true);
            assertEquals(words,local.db.words());
            assertEquals(votes,local.db.choices());
            local.update(PersonalLexicon.decision(JAPANESE,"sんぷうき","",false));
            habitTrial("skenti","せけんてい",false,false);
            habitTrial("ahrniku","はらにく",true,true);
        } finally { weights.set(null,prior); }
    }

    @Test public void manualTwoKeyGapTransfersOnlyWithTwoDifferentWords() throws Exception {
        Field weights=field(QwertyInput.class,"large");
        Object prior=weights.get(null);
        try {
            weights.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            dictionarySession();
            keyboard(true,false);
            mode(Settings.QWERTY_JA,"auto");
            mode(Settings.QWERTY_DEEP,"on");
            mode(Settings.QWERTY_LEARN,"read");
            habitTrial("mubutsu","むきぶつ",true,false);
            habitTrial("desokoai","できそこない",false,false);
            mode(Settings.QWERTY_LEARN,"learn");
            habitTrial("oboroduyo","おぼろづきよ",true,true);
            assertFalse(TapPatterns.hasDouble(local.index.bias()));
            habitTrial("samitama","さきみたま",true,true);
            assertTrue(TapPatterns.hasDouble(local.index.bias()));
            dictionarySession();
            mode(Settings.QWERTY_LEARN,"read");
            int choices=local.db.choices(),words=local.db.words();
            habitTrial("mubutsu","むきぶつ",true,false);
            habitTrial("mubutsu","むきぶつ",true,true);
            habitTrial("desokoai","できそこない",true,true);
            habitTrial("yuokosyi","ゆきおこし",true,true);
            mode(Settings.QWERTY_LEARN,"off");
            habitTrial("mubutsu","むきぶつ",true,false);
            habitTrial("desokoai","できそこない",false,false);
            assertEquals(words,local.db.words());
            assertEquals(choices,local.db.choices());
            local.update(PersonalLexicon.decision(JAPANESE,"さみたま","",false));
            mode(Settings.QWERTY_LEARN,"read");
            assertFalse(TapPatterns.hasDouble(local.index.bias()));
            habitTrial("mubutsu","むきぶつ",true,false);
            habitTrial("desokoai","できそこない",false,false);
        } finally {weights.set(null,prior);}
    }

    @Test public void sameSourcePrivateOrAmbiguousGapsNeverCountTwice() {
        PersonalLexicon dict=new PersonalLexicon();
        for(int i=0;i<5;i++) {
            for(PersonalLexicon.Row row:new PersonalLexicon.Row[]{
                    PersonalLexicon.decision(JAPANESE,"おぼろづよ","おぼろづきよ",false),
                    PersonalLexicon.decision(JAPANESE,"さみたま","さきみたま",true),
                    PersonalLexicon.decision(JAPANESE,"むぶつ","無機物",false),
                    PersonalLexicon.decision(ENGLISH,"missing","missingly",false)})
                dict.publish(dict.merge(row));
        }
        assertFalse(TapPatterns.hasDouble(dict.bias()));
        TapPatterns h=new TapPatterns();
        assertFalse(h.update("mubutsu","kimubutsu",1));
        assertFalse(h.update("mubutsu","mubutsuki",1));
        assertFalse(h.update("mubu5su","mukibu5su",1));
        assertFalse(h.update("mikata","mikikata",1));
        assertFalse(h.update("mubutsu","muwwbutsu",1));
        assertTrue(h.update("mubutsu","mukibutsu",1));
        assertTrue(h.update("samitama","sakimitama",1));
        float[] b=h.snapshot(null);
        long code=TapPatterns.edits(new int[]{2,2},new int[]{2,2},new int[]{10,8},2);
        assertTrue(TapPatterns.skippedPair("mubutsu",code,b)>0);
        assertEquals(0f,TapPatterns.skippedPair("mubutsu",
                TapPatterns.edits(new int[]{2,2},new int[]{2,3},new int[]{10,8},2),b),0);
        assertEquals(0f,TapPatterns.skippedPair("mubutsu",
                TapPatterns.edits(new int[]{2,2},new int[]{2,2},new int[]{8,10},2),b),0);
        assertTrue(h.update("samitama","sakimitama",-1));
        assertNull(h.snapshot(null));
        assertTrue(TapPatterns.skippedPair("mubutsu",code,b)>0);
    }

    @Test public void leadingKeyOfKanaNounNeedsConfirmation() throws Exception {
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"auto");
        for(String[] row:new String[][]{{"iryoukai","いりょうかい","りょうかい"},
                {"zashita","ざした","あした"}}) {
            connection();
            String typed=edgeTaps(true,row[0],"........".substring(0,row[0].length()));
            assertEquals(row[1],typed);
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            assertNotNull(c);
            assertFalse(c.selected);
            assertEquals(row[2],c.replacement);
            finishJapanese(typed,typed);
        }
    }

    @Test public void habitsRejectRepeatedAmbiguousAndPrivateSignals() {
        PersonalLexicon dict=new PersonalLexicon();
        for(int i=0;i<6;i++) {
            for(PersonalLexicon.Row r:new PersonalLexicon.Row[]{
                    PersonalLexicon.decision(JAPANESE,"sんたくき","せんたくき",false),
                    PersonalLexicon.decision(JAPANESE,"sんぷうき","せんぷうき",true),
                    PersonalLexicon.decision(JAPANESE,"sんせい","",false),
                    PersonalLexicon.decision(JAPANESE,"sんたく","選択",false),
                    PersonalLexicon.decision(ENGLISH,"servic","service",false),
                    PersonalLexicon.word(JAPANESE,"せんせい","先生")}) dict.publish(dict.merge(r));
        }
        assertNull(dict.bias());
        PersonalLexicon.Row teach=PersonalLexicon.decision(JAPANESE,"sんぷうき","せんぷうき",false);
        dict.publish(dict.merge(teach));
        float[] before=dict.bias();
        assertTrue(TapPatterns.active(before));
        dict.publish(dict.merge(PersonalLexicon.decision(JAPANESE,"sんぷうき","",false)));
        assertNull(dict.bias());
        assertTrue(TapPatterns.active(before));
        for(int i=0;i<3;i++) {
            TapPatterns h=new TapPatterns();
            assertFalse(h.update("sekken","sekkken",1));
            assertFalse(h.update("kanar","kanara",1));
            assertFalse(h.update("sen5ei","sensei",1));
        }
    }

    @Test public void guardMixedEndingsAndCompetingReadingsAtCommit() throws Exception {
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"auto");
        for(String[] e:new String[][]{{"dekimash","できます"},{"hajimemash","はじめます"},
                {"wakarimash","わかります"},{"ryukai","りゅうかい"},{"mchiukeru","まちうける"},
                {"gpzairmasu","ござります"}}) habitTrial(e[0],e[1],true,false);
    }

    @Test public void archivedResultsFillOnlyUnusedPositionsAndDoNotArmAuto() {
        QwertyInput.Choice initial=QwertyInput.Choice.offer("原文",
                new QwertyCorrection.Match("初案","第二候補",true),1,0,null);
        QwertyInput.Choice added=initial.appendArchived(new QwertyCorrection.Match("保存語","初案",true));
        assertTrue(added.includes(initial));
        assertEquals("初案",added.replacement);
        assertEquals("第二候補",added.alternative);
        assertEquals("保存語",added.reserve);
        assertFalse(added.selected);
        assertSame(added,added.appendArchived(new QwertyCorrection.Match("別候補",true)));
        QwertyInput.Choice normalized=QwertyInput.Choice.offer("原文",
                new QwertyCorrection.Match("初案","原文","第三候補",false),0,0,null);
        assertEquals("第三候補",normalized.alternative);
        assertNull(normalized.reserve);
    }

    @Test public void frequentPersonalWordsRecoverBothStrayAndOmittedKeys() throws Exception {
        dictionarySession();
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"auto");
        mode(Settings.QWERTY_LEARN,"learn");
        for(int i=0;i<4;i++) {
            for(String name:new String[]{"みずたまねこ","はるかぜそら","ねこまるひろば"}) {
                connection();
                type(JAPANESE,name);
                finishJapanese(name,name);
                flushed();
            }
        }
        dictionarySession();
        mode(Settings.QWERTY_LEARN,"read");
        int saved=local.db.words(),votes=local.db.choices();
        assertEquals(3,saved);
        for(boolean choose:new boolean[]{false,true}) {
            habitTrial("hrukazexsora","はるかぜそら",true,choose);
            habitTrial("miztamxaneko","みずたまねこ",true,choose);
            habitTrial("mizgtamaneko","みずたまねこ",true,choose);
            habitTrial("nekmaruhlroba","ねこまるひろば",true,choose);
        }
        for(String draft:new String[]{"みず5あまねこ","みず１あまねこ","みず55あまねこ","みずたまねこ"}) {
            connection();
            type(JAPANESE,draft);
            finishExtra();
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            if(draft.indexOf('5')>=0 && !draft.contains("55")) {
                assertNotNull(draft,c);
                assertEquals("みずたまねこ",c.replacement);
            } else assertTrue(draft,c==null || !"みずたまねこ".equals(c.replacement));
            if(c!=null)assertFalse(c.selected);
            finishJapanese(draft,draft);
        }
        flushed();
        assertEquals(saved,local.db.words());
        assertEquals(votes,local.db.choices());
    }

    @Test public void mixedEnglishPersonalEditsRequireRepeatedEvidenceAndKeepCase() throws Exception {
        dictionarySession();
        keyboard(false,false);
        mode(Settings.QWERTY_EN,"auto");
        for(int i=0;i<3;i++) {
            connection();
            type(ENGLISH,"marbletheory");
            space("marbletheory");
            flushed();
        }
        mode(Settings.QWERTY_LEARN,"read");
        connection();
        type(ENGLISH,"Marletheorry");
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        assertNotNull(c);
        assertEquals("Marbletheory",c.replacement);
        assertFalse(c.selected);
        tapVisibleForm("Marbletheory");
        space("Marletheorry");
        assertEquals("Marbletheory ",text());
        connection();
        type(ENGLISH,"marbleTheory");
        assertNull(SoftCommit.qwertyChoice());
        connection();
        type(ENGLISH,"marble2026");
        assertNull(SoftCommit.qwertyChoice());
    }

    private void archiveFixture() throws Exception {
        dictionarySession();
        for (String word:new String[]{"zorblight","synthetic","synthetic","synthetic"})
            local.update(PersonalLexicon.word(ENGLISH,word,word));
        assertEquals(2,local.db.words());
        local.index=local.db.load(1);
        assertTrue(local.archived());
    }

    @Test public void archivedWordsAreReachableAndDoNotDuplicateOnReuse() throws Exception {
        archiveFixture();
        type(ENGLISH,"zorbliht");
        flushed();
        ShadowLooper.idleMainLooper();
        assertEquals("zorblight",SoftCommit.qwertyChoice().replacement);
        assertFalse(SoftCommit.qwertyChoice().selected);
        assertTrue(SoftCommit.qwertySelect(SoftCommit.qwertyChoice(),1));
        space("zorbliht");
        flushed();
        assertEquals("zorblight ",text());
        assertEquals(2,local.db.words());
        assertEquals(1,local.db.choices());
        dictionarySession();
        assertEquals(2,local.index.size());
        assertEquals(3,local.db.add(PersonalLexicon.word(ENGLISH,"zorblight","zorblight")).count);
    }

    @Test public void archivedWordCannotAppearInAnotherCompositionOrDisabledField() throws Exception {
        archiveFixture();
        type(ENGLISH,"zorbliht");
        type(ENGLISH,"world");
        flushed();
        ShadowLooper.idleMainLooper();
        assertNull(SoftCommit.qwertyChoice());
        assertEquals("world",text());
        for (boolean privacy:new boolean[]{false,true}) {
            type(ENGLISH,"zorbliht");
            if (privacy) ime.info.imeOptions=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
            else mode(Settings.QWERTY_LEARN,"off");
            flushed();
            ShadowLooper.idleMainLooper();
            assertNull(SoftCommit.qwertyChoice());
            mode(Settings.QWERTY_LEARN,"learn");
        }
    }

    private static java.util.concurrent.ThreadPoolExecutor extraQueue() throws Exception {
        return (java.util.concurrent.ThreadPoolExecutor)field(QwertyInput.class,"extraWorker").get(null);
    }

    private static void finishExtra() throws Exception {
        java.util.concurrent.ThreadPoolExecutor queue=extraQueue();
        long until=System.nanoTime()+10_000_000_000L;
        while (!queue.getQueue().isEmpty() && System.nanoTime()<until) Thread.sleep(1);
        assertTrue(queue.getQueue().isEmpty());
        queue.submit(()->{}).get(10,java.util.concurrent.TimeUnit.SECONDS);
        ShadowLooper.idleMainLooper();
    }

    @Test public void delayedModelCannotChangeANewFieldModeSelectionOrCommit() throws Exception {
        Field field=field(QwertyInput.class,"large");
        Object before=field.get(null);
        try {
            field.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            mode(Settings.QWERTY_DEEP,"on");
            mode(Settings.QWERTY_JA,"auto");
            String raw="むさびりくう";
            type(JAPANESE,raw);
            mode(Settings.QWERTY_DEEP,"off");
            finishExtra();
            assertNull(SoftCommit.qwertyChoice());
            mode(Settings.QWERTY_DEEP,"on");
            type(JAPANESE,raw);
            ime.info=normal();
            finishExtra();
            assertNull(SoftCommit.qwertyChoice());
            type(JAPANESE,raw);
            ime.info.inputType|=InputType.TYPE_TEXT_VARIATION_PASSWORD;
            finishExtra();
            assertNull(SoftCommit.qwertyChoice());
            ime.info=normal();
            type(JAPANESE,raw);
            type(JAPANESE,"ありgとう");
            QwertyInput.Choice first=SoftCommit.qwertyChoice();
            assertNotNull(first);
            assertTrue(SoftCommit.qwertySelect(first,0));
            finishExtra();
            assertTrue(SoftCommit.qwertyChoice().explicit);
            assertFalse(SoftCommit.qwertyChoice().selected);
            type(JAPANESE,raw);
            space(raw);
            finishExtra();
            assertEquals(raw+"　",text());
            assertNull(SoftCommit.qwertyChoice());
        } finally { field.set(null,before); }
    }

    @Test public void stalledWorkerNeverBlocksTypingOrQueuesOldReadings() throws Exception {
        Field field=field(QwertyInput.class,"large");
        Object before=field.get(null);
        java.util.concurrent.CountDownLatch started=new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release=new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ThreadPoolExecutor queue=extraQueue();
        try {
            field.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            mode(Settings.QWERTY_DEEP,"on");
            mode(Settings.QWERTY_JA,"auto");
            queue.execute(()->{
                started.countDown();
                try { release.await(8,java.util.concurrent.TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            });
            assertTrue(started.await(3,java.util.concurrent.TimeUnit.SECONDS));
            for(int i=0;i<12;i++) type(JAPANESE,"むさびりくう");
            assertEquals(1,queue.getQueue().size());
            assertEquals("むさびりくう",text());
            assertNull(SoftCommit.qwertyChoice());
            type(JAPANESE,"ありがとう");
            assertTrue(queue.getQueue().isEmpty());
            type(JAPANESE,"むさびりくう");
            release.countDown();
            finishExtra();
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            assertNotNull(c);
            assertFalse(c.selected);
            assertTrue(SoftCommit.qwertySelect(c,1));
            assertTrue(ic.commitText("むさびりくう",1));
            assertEquals("むさぼりくう",text());
        } finally { release.countDown(); field.set(null,before); }
    }

    @Test public void largeModelFillsOnlyAnUnusedSlotAndFollowsSwitches() throws Exception {
        assertFalse(QwertyInput.deepEnabled(ime,false,false));
        assertTrue(QwertyInput.deepEnabled(ime,false,true));
        assertFalse(QwertyInput.deepEnabled(ime,true,true));
        mode(Settings.QWERTY_DEEP,"on");
        assertTrue(QwertyInput.deepEnabled(ime,false,false));
        assertFalse(QwertyInput.deepEnabled(ime,true,true));
        assertTrue(RomanNet.BUILT_IN_BYTES<=1_000_000_000L);
        assertNotNull(RomanLargeWeights.NETWORK);
        Field field=field(QwertyInput.class,"large");
        Object previous=field.get(null);
        try {
            field.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            mode(Settings.QWERTY_JA,"auto");
            type(JAPANESE,"むさびりくう");
            assertNull(SoftCommit.qwertyChoice());
            finishExtra();
            assertNotNull(SoftCommit.qwertyChoice());
            assertEquals("むさぼりくう",SoftCommit.qwertyChoice().replacement);
            assertFalse(SoftCommit.qwertyChoice().selected);
            mode(Settings.QWERTY_DEEP,"off");
            assertFalse(QwertyInput.deepEnabled(ime,false,true));
            // The compact ranker can now solve this word independently.
            type(JAPANESE,"むさびりくう");
            finishExtra();
            assertEquals("むさぼりくう",SoftCommit.qwertyChoice().replacement);
            assertFalse(SoftCommit.qwertyChoice().selected);
            type(JAPANESE,"きょうひす");
            finishExtra();
            assertNull(SoftCommit.qwertyChoice());
            mode(Settings.QWERTY_DEEP,"on");
            type(JAPANESE,"きょうひす");
            finishExtra();
            assertEquals("きょうしつ",SoftCommit.qwertyChoice().replacement);
            assertFalse(SoftCommit.qwertyChoice().selected);
            type(JAPANESE,"ありがとう");
            assertNull(SoftCommit.qwertyChoice());
            Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_NET,false).commit();
            type(JAPANESE,"むさびりくう");
            finishExtra();
            assertNull(SoftCommit.qwertyChoice());
        } finally { field.set(null,previous); }
    }

    @Test public void unambiguousOffsetsPreviewBeforeSecondPassAndCanBeCancelled() {
        NeuralCorrection large=new NeuralCorrection(RomanLargeWeights.NETWORK);
        for(String[] pair:new String[][]{{"dprsmomi","そらみみ"},{"dryyduku","せっつく"}}) {
            String draft=japaneseDraft(pair[0],true);
            TouchEvidence taps=new TouchEvidence();
            for(char key:pair[0].toCharArray())taps.tap(key,(char)0);
            java.util.ArrayList<String> posted=new java.util.ArrayList<>();
            model.enrich(draft,null,null,RegionalJapanese.ALL,false,taps,large,
                    ()->!posted.isEmpty(),m->{
                        assertFalse(m.confident);
                        posted.add(m.value);
                    });
            assertEquals(java.util.Collections.singletonList(pair[1]),posted);
            model.enrich(draft,null,null,RegionalJapanese.ALL,false,taps,large,
                    ()->true,m->fail("cancelled"));
        }
    }

    @Test public void omissionRescoreDoesNotCommitUntilSelected() throws Exception {
        Field weights=field(QwertyInput.class,"large");
        Object previous=weights.get(null);
        try {
            weights.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            keyboard(true,false);
            mode(Settings.QWERTY_DEEP,"on");
            for(String mode:new String[]{"auto",QwertyCorrection.SUGGEST}) {
                mode(Settings.QWERTY_JA,mode);
                for (String[] pair:new String[][]{{"MONOMORI","ものもらい","2"},
                        {"MIIKAKO","みみかき","2"},{"SHAWTA","しゃれた","3"}}) {
                    for(boolean select:new boolean[]{false,true}) {
                        connection();
                        String draft=japaneseTaps(pair[0],true);
                        finishExtra();
                        QwertyInput.Choice c=SoftCommit.qwertyChoice();
                        assertNotNull(pair[0],c);
                        assertEquals(pair[0],pair[1],c.at(Integer.parseInt(pair[2])));
                        assertFalse(c.selected);
                        assertEquals(draft,text());
                        if(select)tapVisibleForm(pair[1]);
                        finishJapanese(draft,select?pair[1]:draft);
                    }
                }
            }
            mode(Settings.QWERTY_JA,"off");
            connection();
            String raw=japaneseTaps("MIIKAKO",true);
            finishExtra();
            assertNull(SoftCommit.qwertyChoice());
            finishJapanese(raw,raw);
        } finally {weights.set(null,previous);}
    }

    @Test public void shiftedThumbsAndOmittedVowelsOnlyFillVacantSlots() throws Exception {
        Field weights=field(QwertyInput.class,"large");
        Object previous=weights.get(null);
        try {
            weights.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            keyboard(true,false);
            mode(Settings.QWERTY_JA,"auto");
            mode(Settings.QWERTY_DEEP,"on");
            for (String[] pair:new String[][]{{"DPRSMOMI","そらみみ","1"},{"DRYYDUKU","せっつく","1"},
                    {"DOKUTRUKU","そくていき","2"},{"HIKRIMN","ひかりもの","3"}}) {
                for(boolean select:new boolean[]{false,true}) {
                    connection();
                    String draft=japaneseTaps(pair[0],true);
                    finishExtra();
                    QwertyInput.Choice c=SoftCommit.qwertyChoice();
                    assertNotNull(pair[0],c);
                    assertEquals(pair[0],pair[1],c.at(Integer.parseInt(pair[2])));
                    assertFalse(c.selected);
                    assertEquals(draft,text());
                    if(select)tapVisibleForm(pair[1]);
                    finishJapanese(draft,select?pair[1]:draft);
                }
            }
            for (String disabled:new String[]{"deep","learn","off"}) {
                connection();
                mode(Settings.QWERTY_DEEP,"deep".equals(disabled)?"off":"on");
                mode(Settings.QWERTY_JA,"off".equals(disabled)?"off":"auto");
                ime.info=normal();
                if ("learn".equals(disabled)) ime.info.imeOptions|=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
                String draft=japaneseTaps("DPRSMOMI",true);
                finishExtra();
                assertNull(disabled,SoftCommit.qwertyChoice());
                finishJapanese(draft,draft);
            }
        } finally { weights.set(null,previous); }
    }

    @Test public void threeSlipsAndTwoConsecutiveOmissionsStayManualAcrossTapAndCommit() throws Exception {
        Field weights=field(QwertyInput.class,"large");
        Object previous=weights.get(null);
        try {
            weights.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            keyboard(true,false);
            mode(Settings.QWERTY_JA,"auto");
            mode(Settings.QWERTY_DEEP,"on");
            for (String[] pair:new String[][]{{"MACHIASE","まちあわせ"},{"SHINJAMAENN","しんかんせん"},
                    {"STAKUMONO","せんたくもの"},{"DOUBIRAUENN","どうぶつえん"}}) {
                String draft=japaneseTaps(pair[0],true);
                finishExtra();
                QwertyInput.Choice c=SoftCommit.qwertyChoice();
                assertNotNull(pair[0],c);
                assertEquals(pair[1],c.replacement);
                assertFalse(c.selected);
                assertEquals(draft,text());
                if ("STAKUMONO".equals(pair[0])) finishJapanese(draft,draft);
                else {
                    tapVisibleForm(pair[1]);
                    finishJapanese(draft,pair[1]);
                }
                connection();
            }
            mode(Settings.QWERTY_DEEP,"off");
            String draft=japaneseTaps("SHINJAMAENN",true);
            finishExtra();
            assertNull(SoftCommit.qwertyChoice());
            finishJapanese(draft,draft);
        } finally {
            weights.set(null,previous);
        }
    }

    @Test public void rankerHandlesTwoSlipsAndOmissionsThroughRealKeyViews() throws Exception {
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"auto");
        mode(Settings.QWERTY_DEEP,"off");
        for (String[] pair:new String[][]{{"SHINJNSENN","しんかんせん"},{"MACHIWADE","まちあわせ"},
                {"SEBAKUMONO","せんたくもの"}}) {
            String raw=japaneseTaps(pair[0],true);
            finishExtra();
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            assertNotNull(raw,c);
            assertEquals(pair[1],c.replacement);
            assertFalse(c.selected);
            assertEquals(raw,text());
            if ("SEBAKUMONO".equals(pair[0])) finishJapanese(raw,raw);
            else {
                tapVisibleForm(pair[1]);
                finishJapanese(raw,pair[1]);
            }
            connection();
        }
        for(String s:new String[]{"しろいねこ","あかいうた","おおきなうた","あさひうた"})
            assertNull(s,model.suggest(JAPANESE,s));
    }

    @Test public void jointRankerSuppliesOmissionsAndKeepsChoicesStable() throws Exception {
        Field weights=field(QwertyInput.class,"large");
        Object old=weights.get(null);
        try {
            weights.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            keyboard(true,false);
            mode(Settings.QWERTY_JA,"auto");
            mode(Settings.QWERTY_DEEP,"on");
            for (String[] pair:new String[][]{{"ATEGOMI","かていごみ"},{"SEOOMU","せおいこむ"},
                    {"TAUYUUS","つゆくさ"},{"TOTTSUKUAUI","とっつきやすい"},{"KYOUHISU","きょうしつ"}}) {
                connection();
                String draft=japaneseTaps(pair[0],true);
                finishExtra();
                QwertyInput.Choice c=SoftCommit.qwertyChoice();
                assertNotNull(pair[0],c);
                assertEquals(pair[0],pair[1],c.replacement);
                assertFalse(c.selected);
                tapVisibleForm(pair[1]);
                assertEquals(draft,text());
                finishJapanese(draft,pair[1]);
            }
            for (int i=0;i<=3;i++) {
                connection();
                String draft=japaneseTaps("DAISUAKU",true);
                QwertyInput.Choice first=SoftCommit.qwertyChoice();
                finishExtra();
                QwertyInput.Choice c=SoftCommit.qwertyChoice();
                assertNotNull(c);
                assertEquals(4,c.size());
                assertFalse(c.selected);
                assertEquals("だいすうがく",c.reserve);
                if (i==1 && first!=null) {
                    assertTrue(c.includes(first));
                    assertTrue(SoftCommit.qwertySelect(first,1));
                } else if (i>0) tapVisibleForm(c.at(i));
                assertEquals(draft,text());
                finishJapanese(draft,c.at(i));
                assertFalse(SoftCommit.qwertySelect(c,1));
            }
            for (String setting:new String[]{Settings.QWERTY_NET,Settings.QWERTY_LITE,Settings.QWERTY_DEEP}) {
                connection();
                boolean lite=setting.equals(Settings.QWERTY_LITE);
                if (setting.equals(Settings.QWERTY_DEEP)) mode(setting,"off");
                else Settings.prefs(ime).edit().putBoolean(setting,lite).commit();
                String draft=japaneseTaps("DAISUAKU",true);
                finishExtra();
                QwertyInput.Choice c=SoftCommit.qwertyChoice();
                assertTrue(setting,c==null || c.reserve==null);
                finishJapanese(draft,draft);
                if (setting.equals(Settings.QWERTY_DEEP)) mode(setting,"on");
                else Settings.prefs(ime).edit().putBoolean(setting,!lite).commit();
            }
        } finally { weights.set(null,old); }
    }

    @Test public void pressedOldTokenIsValidOnlyWhileChipsAreAppended() {
        QwertyInput.Choice a=new QwertyInput.Choice("よあかた","よかった",null,0,false);
        QwertyInput.Choice b=new QwertyInput.Choice("よあかた","よかった","おやかた",0,false,a);
        QwertyInput.Choice c=new QwertyInput.Choice("よあかた","よかった","おやかた","よあけがた",0,false,b,0);
        assertTrue(c.includes(a)); assertTrue(c.includes(b)); assertTrue(c.includes(c));
        assertFalse(a.includes(c)); assertFalse(c.includes(null));
        assertFalse(c.includes(new QwertyInput.Choice("よあかた","よかった",null,0,false)));
    }

    @Test public void supplementalSlotPreservesFirstTapButNotAStaleChip() throws Exception {
        mode(Settings.QWERTY_JA,"suggest");
        mode(Settings.QWERTY_DEEP,"off");
        type(JAPANESE,"きれかr");
        QwertyInput.Choice old=SoftCommit.qwertyChoice();
        assertNotNull(old);
        assertEquals("これから",old.replacement);
        finishExtra();
        assertTrue(SoftCommit.qwertySelect(old,1));
        assertEquals("これから",SoftCommit.qwertyChoice().replacement);
        type(JAPANESE,"きれかr");
        assertFalse(SoftCommit.qwertySelect(old,1));
    }

    @Test public void repeatedLettersAreOnlyManualRegionalVariantsThroughTheKeys() throws Exception {
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"auto");
        for (String[] pair:new String[][]{{"MENSOORE","めんそーれ"},{"WAGANNE","わがんね"},{"DANNE","だんね"}}) {
            for(boolean choose:new boolean[]{false,true}) {
                connection();
                String original=japaneseTaps(pair[0],true);
                QwertyInput.Choice c=SoftCommit.qwertyChoice();
                if (!pair[1].equals(original)) {
                    assertNotNull(original,c);
                    assertEquals(pair[1],c.replacement);
                    assertFalse(c.selected);
                    if (choose) tapVisibleForm(pair[1]);
                } else if (c!=null) assertFalse(c.selected);
                finishJapanese(original,choose?pair[1]:original);
            }
        }
    }

    @Test public void repeatedLetterOptionHonoursTouchAndDialectSwitches() throws Exception {
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"auto");
        for(boolean disableTouch:new boolean[]{true,false}) {
            connection();
            Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_TOUCH,!disableTouch).commit();
            mode(Settings.QWERTY_DIALECT,disableTouch?RegionalJapanese.ALL:RegionalJapanese.OFF);
            String original=japaneseTaps("MENSOORE",true);
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            if(c!=null) {
                assertFalse(c.selected);
                assertNotEquals("めんそーれ",c.replacement);
                if (c.size()>2) assertNotEquals("めんそーれ",c.at(2));
            }
            finishJapanese(original,original);
        }
    }

    @Test public void regionalVocabularyUsesTheSameProtectionForEveryGroup() {
        assertEquals(47,RegionalWords.GROUPS.length);
        for(String group:RegionalWords.GROUPS) {
            String[] words=group.split(" ");
            assertEquals(20,words.length);
            for (String s:words) assertNull(s,model.suggest(JAPANESE,s));
        }
        assertEquals("またあいた",model.suggest(JAPANESE,"またああいた").value);
        assertFalse(model.suggest(JAPANESE,"またああいた").confident);
        for (String s:new String[]{"なにしゆうが","はしりゆう","はしっちゅう","のみゆう","のんじゅう",
                "しとるけん","いくべさ","いくばい","いってるべ","おいでやす","しってんじゃん"})
            assertNull(s,model.suggest(JAPANESE,s));
    }

    @Test public void readingIndexAndPackedLinesPreserveDictionaryBoundaries() {
        dev.mozkey.bridge.meltype.PackedWordSet set=dev.mozkey.bridge.meltype.PackedWordSet.fromLines(
                "# first\nかえる\t0\r\nあるく\nやま\nはしる\t2\nあるく\n",true);
        assertEquals(4,set.count());
        assertTrue(set.contains("かえる"));
        assertTrue(set.contains("はしる"));
        assertTrue(set.hasPrefix("ある"));
        assertFalse(set.contains("かえる\t0"));
        assertNotNull(ReadingIndex.INSTANCE);
        assertFalse(ReadingIndex.INSTANCE.complete(ReadingIndex.INSTANCE.root));
    }

    @Test public void scaledDatabaseLimitKeepsExistingWordsAndStopsGrowth() throws Exception {
        assertEquals(1_000_000_000L,WordDatabase.MAX_BYTES);
        assertEquals(1_000_000_000L,RomanNet.MAX_BYTES);
        assertTrue(RomanWeights.BYTES+(long)RomanLiteWeights.BYTES<=RomanNet.MAX_BYTES);
        assertEquals(250484, RomanLiteWeights.BYTES);
        assertFalse(RomanLiteWeights.NETWORK.lite);
        assertNotNull(RomanWeights.NETWORK);
        File file=new File(ime.getNoBackupFilesDir(),"synthetic-cap-"+java.util.UUID.randomUUID()+".db");
        long cap=256*1024L;
        javax.crypto.KeyGenerator gen=javax.crypto.KeyGenerator.getInstance("AES");
        gen.init(256);
        javax.crypto.SecretKey key=gen.generateKey();
        int stored=0;
        try {
            try (WordDatabase db=new WordDatabase(file,key,cap)) {
                PersonalLexicon index=db.load();
                for(int i=0;i<4000;i++) {
                    String token="synthetic"+(char)('a'+i/676)+(char)('a'+i/26%26)+(char)('a'+i%26);
                    PersonalLexicon.Row r=index.merge(PersonalLexicon.word(ENGLISH,token,token));
                    try { db.save(r); }
                    catch (WordDatabase.Capacity full) { break; }
                    index.publish(r);
                    stored++;
                    assertTrue(db.bytes()<=cap);
                }
                assertTrue("capacity reached, stored="+stored,db.atCapacity());
                assertTrue(stored>0 && stored<4000);
                assertTrue(db.bytes()<=cap);
            }
            try (WordDatabase db=new WordDatabase(file,key,cap)) {
                assertEquals(stored,db.load().size());
            }
        } finally { android.database.sqlite.SQLiteDatabase.deleteDatabase(file); }
    }

    @Test public void databaseContainsNoPlainInputAndDoesNotOpenWithDifferentKey() throws Exception {
        dictionarySession();
        type(ENGLISH,"zorblight");
        space("zorblight");
        flushed();
        assertEquals(1,local.index.size());
        local.db.close();
        byte[] raw=java.nio.file.Files.readAllBytes(testDb.toPath());
        assertFalse(new String(raw,java.nio.charset.StandardCharsets.ISO_8859_1).contains("zorblight"));
        javax.crypto.KeyGenerator gen=javax.crypto.KeyGenerator.getInstance("AES");
        gen.init(256);
        try (WordDatabase wrong=new WordDatabase(testDb,gen.generateKey())) {
            fail("unexpected database open");
        } catch (java.security.GeneralSecurityException expected) {}
        dictionarySession();
        assertEquals(1,local.index.size());
    }
    private void stateBeforeEnglish(String shown,String reading,char last,boolean picked) {
        SoftCommit.qwertyKey(JAPANESE,false,last,(char)0);
        assertTrue(ic.setComposingText(shown,1));
        SoftCommit.qwertySegments(shown,reading,java.util.Collections.singletonList(
                new String[]{shown,reading,"0"}),picked);
        SoftCommit.qwertyAlphabetPage();
    }
    private void mixedDraft(String raw,String en){
        for(int i=0;i<en.length();i++) {
            SoftCommit.qwertyKey(ENGLISH,false,Character.toLowerCase(en.charAt(i)),(char)0);
            assertTrue(ic.setComposingText(raw+en.substring(0,i+1),1));
        }
    }

    @Test public void mixedFinalNOnKeyboardOffersPreviousJapaneseSurfaceOnlyByTap() throws Exception {
        keyboard(true,false);
        Settings.prefs(ime).edit().putString(Settings.QWERTY_JA,"auto").putString(Settings.QWERTY_EN,"auto").commit();
        key(214,616); // N
        ic.setComposingText("パソコン",1);
        SoftCommit.qwertySegments("パソコン","ぱそこん",java.util.Collections.singletonList(
                new String[]{"パソコン","ぱそこん","0"}),false);
        key(20,719);
        keys.getChildAt(26).setContentDescription("かな入力キーボード");
        String suffix="USB";
        for(int i=0;i<suffix.length();i++){
            int[] xs={253,58,175},ys={520,568,616};
            key(xs[i],ys[i]);
            ic.setComposingText("ぱそこn"+suffix.substring(0,i+1),1);
        }
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        assertNotNull(c);
        assertFalse(c.selected);
        assertEquals("パソコンUSB",c.replacement);
        assertEquals("ぱそこnUSB",text());
        tapVisibleForm("パソコンUSB");
        key(140,720);
        assertTrue(ic.commitText("ぱそこnUSB",1));
        assertEquals("パソコンUSB",text());
    }
    @Test public void mixedManualChoiceIsNeverLearnedOrAutomatic() throws Exception {
        dictionarySession();
        Settings.prefs(ime).edit().putString(Settings.QWERTY_EN,"auto").commit();
        for(int i=0;i<4;i++){
            connection();
            stateBeforeEnglish("写真","しゃしん",'n',false);
            mixedDraft("しゃしn","JPEG");
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            assertNotNull(c);assertFalse(c.selected);
            if(i<3)assertTrue(SoftCommit.qwertySelect(c,1));
            SoftCommit.qwertyKey(null,true);
            assertTrue(ic.commitText("しゃしnJPEG",1));
            assertEquals(i<3?"写真JPEG":"しゃしnJPEG",text());
        }
        flushed();
        assertEquals(0,local.index.size());
    }
    @Test public void mixedPrefixMustBeExactAndCapturedOnTheSameEditor() {
        stateBeforeEnglish("写真","しゃしん",'n',false);
        mixedDraft("しゃすn","JPEG");
        assertNull(SoftCommit.qwertyChoice());
        connection();
        stateBeforeEnglish("写真","しゃしん",'n',false);
        ime.info=normal();
        mixedDraft("しゃしn","JPEG");
        assertNull(SoftCommit.qwertyChoice());
        connection();
        stateBeforeEnglish("写真","しゃしん",'n',false);
        SoftCommit.qwertyKey(null,false);
        mixedDraft("しゃしn","JPEG");
        assertNull(SoftCommit.qwertyChoice());
    }
    @Test public void mixedDoNotOfferWhenSettingsOrEditorForbidIt() {
        for(int i=0;i<6;i++){
            connection();
            ime.info=normal();
            Settings.prefs(ime).edit().clear().commit();
            if(i==0)Settings.prefs(ime).edit().putString(Settings.QWERTY_JA,"off").commit();
            if(i==1)Settings.prefs(ime).edit().putString(Settings.QWERTY_EN,"off").commit();
            if(i==2)Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_STRONG,false).commit();
            if(i==3)ime.info.inputType|=InputType.TYPE_TEXT_VARIATION_PASSWORD;
            if(i==4)ime.info.imeOptions|=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
            stateBeforeEnglish("保存","ほぞん",'n',i==5);
            mixedDraft("ほぞn","PDF");
            assertNull("guard "+i,SoftCommit.qwertyChoice());
        }
    }
    @Test public void mixedDigitsUrlsExpiryAndLiteralNRemainUnchanged() {
        assertNull(AlphabetBoundary.start(ime.info,"n","ん",0));
        assertNull(AlphabetBoundary.start(ime.info,"Node","のーどん",0));
        assertNull(AlphabetBoundary.start(ime.info,"写真","しゃし",0));
        for(String s:new String[]{"3","@",".","-","/"," "}) {
            AlphabetBoundary b=AlphabetBoundary.start(ime.info,"通信","つうしん",100);
            assertFalse(b.advance(ime.info,s.charAt(0),101));
        }
        AlphabetBoundary b=AlphabetBoundary.start(ime.info,"通信","つうしん",100);
        assertFalse(b.advance(ime.info,'a',7000));
        stateBeforeEnglish("写真","しゃしん",'i',false);
        mixedDraft("しゃしn","JPEG");
        assertNull(SoftCommit.qwertyChoice());
    }
    @Test public void mixedRetainsPriorKanjiAndExactLatinCase() {
        stateBeforeEnglish("電子連","でんしれん",'n',false);
        mixedDraft("電子れn","AI");
        SoftCommit.qwertySegments("電子れnAI","でんしれnAI",java.util.Arrays.asList(
                new String[]{"電子","でんし","0"},new String[]{"れnAI","れnAI","0"}),false);
        QwertyInput.Choice c=SoftCommit.qwertyChoice();
        assertNotNull(c);assertEquals("電子連AI",c.replacement);
        assertTrue(SoftCommit.qwertySelect(c,1));
        SoftCommit.qwertyKey(null,true);
        assertTrue(ic.commitText("電子れnAI。",1));
        assertEquals("電子連AI。",text());
    }
    @Test public void mixedNeverDuplicatesAnAlreadyCorrectConversion() {
        stateBeforeEnglish("パソコン","ぱそこん",'n',false);
        mixedDraft("パソコン","USB");
        assertNull(SoftCommit.qwertyChoice());
        SoftCommit.qwertyKey(null,true);
        assertTrue(ic.commitText("パソコンUSB",1));
        assertEquals("パソコンUSB",text());
    }
    @Test public void singleNRequiresACompleteUniqueKeyMatch() {
        TouchModel engine=new TouchModel();
        TouchEvidence keys=new TouchEvidence();
        for(char c:"hikrimn".toCharArray())keys.tap(c,(char)0);
        String text="ひkりmん",normal=RomajiDetector.lettersForReading(text,false);
        assertEquals("hikrimnn",normal);
        assertEquals("hikrimn",engine.spelling(text,keys,normal));
        assertNull(engine.spelling("ひkりmんを",keys,normal));
        keys.tap('n',(char)0);
        assertNull(engine.spelling(text,keys,normal));
    }
    @Test public void convertedSingleNCandidateRequiresManualTap() throws Exception {
        Field weights=field(QwertyInput.class,"large");
        Object saved=weights.get(null);
        try{
            weights.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            keyboard(true,false);
            mode(Settings.QWERTY_JA,"auto");
            mode(Settings.QWERTY_DEEP,"on");
            mode(Settings.QWERTY_LEARN,"off");
            for(boolean pick:new boolean[]{false,true}) {
                connection();
                edgeTaps(true,"hikrimn",".......");
                ic.setComposingText("非k里mん",1);
                SoftCommit.qwertySegments("非k里mん","ひkりmん",java.util.Arrays.asList(
                        new String[]{"非k","ひk","0"},new String[]{"里","り","0"},new String[]{"mん","mん","0"}),false);
                finishExtra();
                QwertyInput.Choice c=SoftCommit.qwertyChoice();
                assertNotNull(c);assertFalse(c.selected);
                assertTrue("ひかりもの".equals(c.replacement) || "ひかりもの".equals(c.alternative) ||
                        "ひかりもの".equals(c.reserve));
                if(pick)tapVisibleForm("ひかりもの");
                SoftCommit.qwertyKey(null,true);
                assertTrue(ic.commitText("非k里mん",1));
                assertEquals(pick?"ひかりもの":"非k里mん",text());
            }
        }finally{weights.set(null,saved);}
    }
    @Test public void honorificOnOneConvertedSegmentKeepsOriginal() throws Exception {
        java.util.List<String[]> parts=java.util.Collections.singletonList(new String[]{"お寿司","おすし","0"});
        assertTrue(model.convertedHonorific("お寿司","おすし",parts));
        assertFalse(model.convertedHonorific("おすし","おすし",parts));
        assertFalse(model.convertedHonorific("お寿司","おすs",parts));
        assertFalse(model.convertedHonorific("お寿司","おすし",java.util.Arrays.asList(
                new String[]{"お","お","0"},new String[]{"寿司","すし","0"})));
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"auto");
        edgeTaps(true,"osushi","......");
        ic.setComposingText("お寿司",1);
        SoftCommit.qwertySegments("お寿司","おすし",parts,false);
        finishExtra();
        assertNull(SoftCommit.qwertyChoice());
        SoftCommit.qwertyKey(null,true);
        ic.commitText("お寿司",1);
        assertEquals("お寿司",text());
    }
    @Test public void crossingReturnMayOfferButDoesNotSendALetter() {
        java.util.List<float[]> hook=java.util.Arrays.asList(new float[]{0,0,0},new float[]{.1f,.36f,48},
            new float[]{.21f,.73f,128},new float[]{-.08f,.42f,193},new float[]{-.32f,.17f,273});
        assertEquals(StrokeIntent.OFFER,StrokeIntent.classify(hook,273,1,1));
        java.util.List<float[]> slip=java.util.Arrays.asList(new float[]{0,0,0},new float[]{.01f,.02f,85},
            new float[]{.05f,.17f,194},new float[]{.21f,.77f,216},new float[]{-.32f,.17f,274});
        assertEquals(StrokeIntent.TAP,StrokeIntent.classify(slip,274,1,1));
    }
    @Test public void missedInteriorLetterOnlyFillsSpareGlideSlots() throws Exception {
        // Deterministic synthetic short path, original spellings from Sumire.
        float[] path={.40919796f,.8228068f,0,.39632076f,.81482524f,12,.3651697f,.7691002f,9,
                .3133843f,.7127144f,14,.25496197f,.6625996f,8,.19318905f,.59192663f,6,
                .14279418f,.53781754f,6,.11225718f,.50817055f,12,.10092471f,.49034134f,14};
        String[] rows={"か","ぁ","ゔぁ","ば","ざ","だ","あ"};
        GlideAlternatives review=new GlideAlternatives();
        QwertyCorrection.Match before=JapaneseGlide.predict(model,rows[0],rows,path,
                GlideSamples.layout(),RegionalJapanese.ALL,true,review);
        String spare=review.suggest(rows[0],path,before);
        QwertyCorrection.Match ordinary=spare==null?before:JapaneseGlide.append(rows[0],before,spare);
        BriefPaths.Plan plan=BriefPaths.plan(review.shortTrace,rows[0],path,ordinary);
        assertNotNull(plan);
        assertEquals("ちゃ",plan.word);
        assertFalse(plan.apply(rows[0],ordinary).confident);
        QwertyCorrection.Match full=new QwertyCorrection.Match("あ","い","う","え",false);
        assertSame(full,plan.apply(rows[0],full));
        for(boolean enabled:new boolean[]{false,true}){
            connection();
            glideKeys("今日の","きょうの");
            mode(Settings.QWERTY_JA,"auto");
            Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_GLIDE_REVIEW,enabled).commit();
            Glide.typePrediction(rows[0],"きょうの",model,before,null,-1,spare,plan);
            ShadowLooper.idleMainLooper(180,java.util.concurrent.TimeUnit.MILLISECONDS);
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            if(enabled) {
                assertNotNull(c);assertFalse(c.selected);
                assertEquals("今日のちゃ",c.at(1));
                tapVisibleForm(c.label(1),"今日のちゃ",320);
            } else assertNull(c);
            finishJapanese("今日のか",enabled?"今日のちゃ":"今日のか");
        }
    }
    @Test public void compactModesOfferAMissingSyllableOnlyOnExplicitSelection() throws Exception {
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"auto");
        mode(Settings.QWERTY_DEEP,"off");
        mode(Settings.QWERTY_LEARN,"off");
        for(boolean lite:new boolean[]{true,false}) {
            Settings.prefs(ime).edit().putBoolean(Settings.QWERTY_LITE,lite).commit();
            for(boolean pick:new boolean[]{false,true}) {
                connection();
                String shown=edgeTaps(true,"denbangou",".........");
                finishExtra();
                QwertyInput.Choice c=SoftCommit.qwertyChoice();
                assertNotNull(c);
                assertFalse(c.selected);
                assertEquals("でんわばんごう",c.at(1));
                assertTrue(c.size()<=3);
                if(pick)tapVisibleForm(c.label(1),"でんわばんごう",320);
                finishJapanese(shown,pick?"でんわばんごう":shown);
            }
            connection();
            String shown=edgeTaps(true,"ohayouzaimasu",".............");
            finishExtra();
            QwertyInput.Choice c=SoftCommit.qwertyChoice();
            assertNotNull(c);
            assertFalse(c.selected);
            assertEquals("おはございます",c.at(1));
            assertEquals("おはようございます",c.at(2));
            assertEquals(3,c.size());
            finishJapanese(shown,shown);
        }
    }

    @Test public void twoMissingKeysRemainManualInFourthSlot() throws Exception {
        Field weights=field(QwertyInput.class,"large");
        Object prior=weights.get(null);
        try {
            weights.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            keyboard(true,false);
            mode(Settings.QWERTY_JA,"auto");
            mode(Settings.QWERTY_DEEP,"on");
            mode(Settings.QWERTY_LEARN,"off");
            for(boolean pick:new boolean[]{false,true}) {
                connection();
                String shown=edgeTaps(true,"urireru",".......");
                finishExtra();
                QwertyInput.Choice c=SoftCommit.qwertyChoice();
                assertNotNull(c);assertFalse(c.selected);
                assertEquals(5,c.size());
                assertEquals("うりきれる",c.at(4));
                assertFalse(SoftCommit.qwertySelect(c,5));
                if(pick)tapVisibleForm(c.label(4),"うりきれる",320);
                finishJapanese(shown,pick?"うりきれる":shown);
                assertFalse(SoftCommit.qwertySelect(c,4));
            }
            for(String guard:new String[]{Settings.QWERTY_TOUCH,Settings.QWERTY_STRONG,
                    Settings.QWERTY_NET,Settings.QWERTY_LITE}) {
                connection();
                boolean lite=guard.equals(Settings.QWERTY_LITE);
                Settings.prefs(ime).edit().putBoolean(guard,lite).commit();
                String shown=edgeTaps(true,"urireru",".......");
                finishExtra();
                QwertyInput.Choice c=SoftCommit.qwertyChoice();
                assertTrue(guard,c==null || c.extra==null);
                finishJapanese(shown,shown);
                Settings.prefs(ime).edit().putBoolean(guard,!lite).commit();
            }
        } finally { weights.set(null,prior); }
    }
    @Test public void missedKeysNeverOverrideVotesOrReorderOlderChips(){
        TouchEvidence t=new TouchEvidence();
        for(char c:"urireru".toCharArray())t.tap(c,(char)0);
        String raw="うりれる";
        QwertyCorrection.Match m=new QwertyCorrection.Match("いれる","くりいれる","うれきれる",false);
        assertSame(m,MissedKeys.fill(model,raw,m,RegionalJapanese.ALL,t,()->true));
        assertSame(m,MissedKeys.fill(model,raw,m,RegionalJapanese.ALL,null,null));
        assertSame(m,MissedKeys.fill(model,"ありがとう",m,RegionalJapanese.ALL,t,null));
        QwertyCorrection.Match choice=new QwertyCorrection.Match("いれる",true);
        assertSame(choice,MissedKeys.fill(model,raw,choice,RegionalJapanese.ALL,t,null));
        QwertyCorrection.Match filled=MissedKeys.fill(model,raw,m,RegionalJapanese.ALL,t,null);
        assertEquals("うりきれる",filled.extra);
        assertFalse(filled.confident);
        QwertyInput.Choice first=QwertyInput.Choice.offer(raw,m,0,0,null);
        QwertyInput.Choice next=QwertyInput.Choice.offer(raw,filled,0,0,first);
        assertTrue(next.extendsStrip(first));
        assertTrue(next.includes(first));
        assertFalse(first.extendsStrip(next));
        assertFalse(next.extendsStrip(QwertyInput.Choice.offer(raw,m,1,0,null)));
        assertFalse(next.extendsStrip(new QwertyInput.Choice(raw,"いれる","あ",0,false)));
        assertFalse(next.extendsStrip(new QwertyInput.Choice(raw,"いれる",null,0,true)));
        assertSame(next,next.appendArchived(new QwertyCorrection.Match("よむ",false)));
        assertEquals(4,QwertyInput.Choice.offer(filled.extra,filled,0,0,null).size());
        JapaneseTail tail=JapaneseTail.locate(model,"今日の"+raw,"きょうの"+raw,RegionalJapanese.ALL,null);
        assertNotNull(tail);
        assertEquals("今日のうりきれる",tail.join(filled).extra);
    }

    @Test public void rivalGapVetoesMixedAutomaticCorrectionAtCommitOnlyWhenNeeded() throws Exception {
        keyboard(true,false);
        mode(Settings.QWERTY_JA,"auto");
        mode(Settings.QWERTY_LEARN,"off");
        mode(Settings.QWERTY_DEEP,"off");
        for(boolean choose:new boolean[]{false,true}) {
            habitTrial("ohaygozaimasu","おはようございます",true,choose);
            habitTrial("setsuzokhi","せつぞくし",true,choose);
            habitTrial("toshikzann","としこうざん",true,choose);
        }
        mode(Settings.QWERTY_JA,"off");
        connection();
        String text=edgeTaps(true,"ohaygozaimasu",".............");
        assertNull(SoftCommit.qwertyChoice());
        finishJapanese(text,text);
    }

    @Test public void aSlipOnReleaseRemainsATapAtDifferentKeySizes() {
        for(float scale:new float[]{.8f,1f,1.65f}) {
            float w=39*scale,h=48*scale;
            for(int ms:new int[]{190,262,360}) {
                java.util.List<float[]> slip=new java.util.ArrayList<>();
                java.util.List<float[]> intended=new java.util.ArrayList<>();
                for(int k=0;k<=16;k++){
                    double f=k/16.0;
                    float at=(float)Math.round(ms*f);
                    float drift=1.11f*(float)Math.pow(f,3);
                    float glide=1.11f*(float)(.5-.5*Math.cos(f*Math.PI));
                    slip.add(new float[]{w*4,h*(2+drift),at});
                    intended.add(new float[]{w*4,h*(2+glide),at});
                }
                assertEquals(StrokeIntent.TAP,StrokeIntent.classify(slip,ms,w,h));
                assertEquals(StrokeIntent.SEND,StrokeIntent.classify(intended,ms,w,h));
            }
            java.util.List<float[]> roll=java.util.Arrays.asList(
                new float[]{0,0,0},new float[]{w*.66f,0,50},
                new float[]{w*.80f,h*.06f,102},new float[]{w*.44f,0,190},new float[]{w*.11f,0,236});
            assertEquals(StrokeIntent.TAP,StrokeIntent.classify(roll,236,w,h));
        }
    }

    @Test public void sameEditorRestartRejectsAlreadyComputedResultAndPressedChip() throws Exception {
        Field weights=field(QwertyInput.class,"large");
        Object prior=weights.get(null);
        try {
            weights.set(null,new NeuralCorrection(RomanLargeWeights.NETWORK));
            keyboard(true,false);
            mode(Settings.QWERTY_DEEP,"on");
            mode(Settings.QWERTY_JA,"auto");
            mode(Settings.QWERTY_LEARN,"off");
            EditorInfo reused=ime.info;
            for(int pass=0;pass<2;pass++) {
                connection();
                String raw=edgeTaps(true,"urireru",".......");
                assertEquals("うりれる",raw);
                java.util.concurrent.ThreadPoolExecutor queue=extraQueue();
                long limit=System.nanoTime()+10_000_000_000L;
                while((!queue.getQueue().isEmpty() || queue.getActiveCount()!=0) && System.nanoTime()<limit)
                    Thread.sleep(1);
                queue.submit(()->{}).get(10,java.util.concurrent.TimeUnit.SECONDS);
                // A callback from the old word is ready on the main looper.
                QwertyInput.Choice before=SoftCommit.qwertyChoice();
                BaseInputConnection first=editor;
                if(pass==0) {
                    connection();
                    assertSame(reused,ime.info);
                    assertNotSame(first,editor);
                } else {
                    assertTrue(ic.finishComposingText());
                    assertSame(first,editor);
                }
                type(JAPANESE,"ありがとう");
                finishExtra();
                assertNull(SoftCommit.qwertyChoice());
                if(before!=null)assertFalse(SoftCommit.qwertySelect(before,1));
                assertTrue(ic.commitText("ありがとう",1));
                assertEquals(pass==0?"ありがとう":raw+"ありがとう",text());
                if(pass==0)assertEquals(raw,first.getEditable().toString());
            }
            connection();
            habitTrial("urireru","うりきれる",true,true);
        }finally{weights.set(null,prior);}
    }

    @Test public void protectedGapTapsCannotUpdateWordsVotesOrPatterns() throws Exception {
        dictionarySession();
        keyboard(true,false);
        mode(Settings.QWERTY_LEARN,"learn");
        mode(Settings.QWERTY_JA,"auto");
        mode(Settings.QWERTY_DEEP,"on");
        for(int i=0;i<3;i++){
            connection();
            ime.info=normal();
            if(i==0)ime.info.inputType|=InputType.TYPE_TEXT_VARIATION_PASSWORD;
            if(i==1)ime.info.inputType|=InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD;
            if(i==2)ime.info.imeOptions=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
            String raw=edgeTaps(true,"ohaygozaimasu",".............");
            finishExtra();
            assertNull(SoftCommit.qwertyChoice());
            finishJapanese(raw,raw);
            flushed();
            assertEquals(0,local.db.words());
            assertEquals(0,local.db.choices());
            assertFalse(TapPatterns.active(local.index.bias()));
        }
        ime.info=normal();
        habitTrial("ohaygozaimasu","おはようございます",true,true);
        assertTrue(local.db.choices()>0);
    }

    @Test public void twoValidReadingsKeepAmbiguousVowelCorrectionManual() throws Exception {
        keyboard(true, false);
        mode(Settings.QWERTY_JA, "auto");
        mode(Settings.QWERTY_DIALECT, "off");
        String draft = japaneseTaps("MATAAITA", false);
        assertEquals("またあいた", draft);
        finishExtra();
        QwertyInput.Choice offer = SoftCommit.qwertyChoice();
        assertNotNull(offer);
        assertFalse(offer.selected);
        assertEquals("またあした", offer.replacement);
        finishJapanese(draft, draft);
    }
}
