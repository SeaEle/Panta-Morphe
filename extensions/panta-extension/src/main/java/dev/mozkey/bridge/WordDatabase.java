// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteFullException;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Private, no-backup, encrypted aggregates. All I/O runs on one worker. */
final class WordDatabase implements AutoCloseable {
    static final long MAX_BYTES=1_000_000_000L;
    static final int HOT=4096;
    private static final int NEAR=72;
    private volatile int words,choices;
    static final class Capacity extends IOException {}
    private final File path;
    private final long ceiling;
    private volatile long used;
    private volatile boolean full;
    private static final String NAME="panta-qwerty-words-v1.db";
    private static final String ALIAS="dev.mozkey.panta.qwerty.words.v1";
    private static final String KEYSTORE="AndroidKeyStore";
    private static final String CIPHER="AES/GCM/NoPadding";
    private static final String KEY_ID="dictionary-key";
    private final SQLiteDatabase db;
    private final SecretKey dataKey;
    private final Mac index;

    static File file(Context ctx) { return new File(ctx.getNoBackupFilesDir(),NAME); }

    static WordDatabase open(Context ctx) throws Exception {
        KeyStore store=KeyStore.getInstance(KEYSTORE);
        store.load(null);
        SecretKey master=(SecretKey)store.getKey(ALIAS,null);
        if (master==null) {
            // Do not create a new key over an existing dictionary if storage is locked.
            if (file(ctx).exists() && file(ctx).length()>0) throw new GeneralSecurityException();
            KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,KEYSTORE);
            gen.init(new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
            master=gen.generateKey();
        }
        return new WordDatabase(file(ctx),master);
    }

    static void erase(Context ctx) throws Exception {
        File path=file(ctx);
        KeyStore store=KeyStore.getInstance(KEYSTORE);
        store.load(null);
        store.deleteEntry(ALIAS);
        if (path.exists() && !SQLiteDatabase.deleteDatabase(path)) throw new IOException();
    }

    WordDatabase(File path,SecretKey master) throws Exception {
        // The two small calibration files and their atomic replacements
        // share the same overall 1 GB limit as the encrypted dictionary.
        this(path,master,MAX_BYTES-64L*1024);
    }

    WordDatabase(File path,SecretKey master,long budget) throws Exception {
        if (budget>MAX_BYTES || budget<131072L) throw new IllegalArgumentException();
        this.path=path;
        db=SQLiteDatabase.openOrCreateDatabase(path,null);
        try {
            // One small, atomic aggregate per statement. Keep the rollback journal within
            // the same storage budget. The cap is a limit, never a preallocation.
            db.disableWriteAheadLogging();
            long page=db.getPageSize();
            long reserve=Math.min(16L*1024*1024,budget/4);
            ceiling=(budget-reserve)/page*page;
            // Keep a larger legacy archive readable without silently evicting words.
            // Refuse every subsequent write when it no longer fits the new cap.
            full=path.length()>=ceiling;
            long applied=full ? ceiling : db.setMaximumSize(ceiling);
            if (applied>ceiling || applied<=0) throw new IOException();
            db.execSQL("CREATE TABLE IF NOT EXISTS word_data (id TEXT PRIMARY KEY, payload BLOB NOT NULL,"+
                    " weight INTEGER NOT NULL, head TEXT, tail TEXT, kind INTEGER NOT NULL) WITHOUT ROWID");
            db.execSQL("CREATE INDEX IF NOT EXISTS hottest ON word_data(weight DESC,id)");
            db.execSQL("CREATE INDEX IF NOT EXISTS by_head ON word_data(head,weight DESC)");
            db.execSQL("CREATE INDEX IF NOT EXISTS by_tail ON word_data(tail,weight DESC)");
            db.execSQL("CREATE INDEX IF NOT EXISTS by_kind ON word_data(kind)");
            // Unwrap once per session. Never put an unprotected key or raw word in SQLite.
            byte[] wrapped=null;
            try (Cursor cur=db.rawQuery("SELECT payload FROM word_data WHERE id=?",new String[]{KEY_ID})) {
                if (cur.moveToFirst()) wrapped=cur.getBlob(0);
            }
            byte[] material=wrapped==null ? new byte[64] : open(master,KEY_ID,wrapped);
            try {
                if (material.length!=64) throw new GeneralSecurityException();
                if (wrapped==null) {
                    new java.security.SecureRandom().nextBytes(material);
                    put(KEY_ID,seal(master,KEY_ID,material),0,null,null,-1);
                }
                dataKey=new SecretKeySpec(material,0,32,"AES");
                index=Mac.getInstance("HmacSHA256");
                index.init(new SecretKeySpec(material,32,32,"HmacSHA256"));
            } finally { Arrays.fill(material,(byte)0); }
            try (Cursor c=db.rawQuery("SELECT kind,count(*) FROM word_data GROUP BY kind",null)) {
                while (c.moveToNext()) {
                    int kind=c.getInt(0);
                    if (kind==0) words=c.getInt(1);
                    else if (kind>0) choices+=c.getInt(1);
                }
            }
            measure();
        } catch (Exception e) {
            db.close();
            throw e;
        }
    }

    private static byte[] aad(String id) {
        return ("panta-words-v1/"+id).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] seal(SecretKey key,String id,byte[] input) throws GeneralSecurityException {
        Cipher cipher=Cipher.getInstance(CIPHER);
        cipher.init(Cipher.ENCRYPT_MODE,key);
        cipher.updateAAD(aad(id));
        byte[] iv=cipher.getIV();
        if (iv==null || iv.length!=12) throw new GeneralSecurityException();
        byte[] body=cipher.doFinal(input);
        byte[] blob=Arrays.copyOf(iv,iv.length+body.length);
        System.arraycopy(body,0,blob,iv.length,body.length);
        return blob;
    }

    private static byte[] open(SecretKey key,String id,byte[] blob) throws GeneralSecurityException {
        if (blob==null || blob.length<28) throw new GeneralSecurityException();
        Cipher cipher=Cipher.getInstance(CIPHER);
        cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,blob,0,12));
        cipher.updateAAD(aad(id));
        return cipher.doFinal(blob,12,blob.length-12);
    }

    private void measure() {
        used=path.length()+new File(path+"-journal").length()+new File(path+"-wal").length()
                +new File(path+"-shm").length();
        if (used>=ceiling) full=true;
    }
    long bytes() { return used; }
    boolean atCapacity() { return full; }

    int words() { return words; }
    int choices() { return choices; }

    private void put(String id,byte[] blob,int weight,String head,String tail,int kind) throws Capacity {
        measure();
        if (full) throw new Capacity();
        try {
            db.execSQL("INSERT OR REPLACE INTO word_data(id,payload,weight,head,tail,kind) VALUES (?,?,?,?,?,?)",
                    new Object[]{id,blob,weight,head,tail,kind});
        } catch (SQLiteFullException out) {
            full=true;
            throw new Capacity();
        } finally { measure(); }
    }

    void save(PersonalLexicon.Row row) throws Exception {
        ByteArrayOutputStream buf=new ByteArrayOutputStream();
        try (DataOutputStream out=new DataOutputStream(buf)) {
            out.writeByte(row.kind);
            out.writeUTF(row.language.name());
            out.writeUTF(row.key);
            out.writeUTF(row.value);
            out.writeInt(row.count);
        }
        String id=tag("r:"+row.index());
        String letters=row.kind!=PersonalLexicon.WORD ? null :
                row.language==QwertyCorrection.Language.JAPANESE ?
                dev.mozkey.bridge.meltype.RomajiDetector.lettersForReading(row.key,false) : row.key;
        int weight=32-Integer.numberOfLeadingZeros(row.count);
        put(id,seal(dataKey,id,buf.toByteArray()),weight,band(row.language,letters,true),
            band(row.language,letters,false),row.kind);
    }

    // A second, independent key protects lookups. Only equality, a coarse
    // frequency bucket and the record category are visible in the database.
    private String tag(String source) {
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                index.doFinal(source.getBytes(StandardCharsets.UTF_8)));
    }

    private String band(QwertyCorrection.Language lang,String keys,boolean head) {
        if (keys==null || keys.length()<3) return null;
        int p=head ? 0 : keys.length()-3;
        return tag((head?"h:":"t:")+lang.ordinal()+":"+keys.substring(p,p+3)).substring(0,16);
    }

    private PersonalLexicon.Row read(Cursor c) throws Exception {
        String id=c.getString(0);
        byte[] bytes=open(dataKey,id,c.getBlob(1));
        try (DataInputStream in=new DataInputStream(new ByteArrayInputStream(bytes))) {
            int kind=in.readUnsignedByte();
            QwertyCorrection.Language lang=QwertyCorrection.Language.valueOf(in.readUTF());
            String key=in.readUTF(), value=in.readUTF();
            int count=in.readInt();
            if (kind>2 || count<=0 || in.available()!=0) throw new IOException();
            PersonalLexicon.Row row=new PersonalLexicon.Row(id,kind,lang,key,value,count);
            if (!id.equals(tag("r:"+row.index()))) throw new IOException();
            return row;
        } finally { Arrays.fill(bytes,(byte)0); }
    }

    private PersonalLexicon.Row find(String key) throws Exception {
        try (Cursor c=db.rawQuery("SELECT id,payload FROM word_data WHERE id=?",
                new String[]{tag("r:"+key)})) {
            return c.moveToFirst() ? read(c) : null;
        }
    }

    // Single writer. Always merge against the durable record, even after cache eviction.
    PersonalLexicon.Row add(PersonalLexicon.Row input) throws Exception {
        PersonalLexicon.Row old=find(input.index());
        PersonalLexicon.Row merged=PersonalLexicon.aggregate(input,old);
        save(merged);
        if (old==null) {
            if (input.kind==PersonalLexicon.WORD) words++; else choices++;
        }
        return merged;
    }

    private void collect(PersonalLexicon into,String query,String... args) throws Exception {
        try (Cursor c=db.rawQuery(query,args)) {
            while (c.moveToNext()) into.publish(read(c));
        }
    }

    PersonalLexicon load() throws Exception { return load(HOT); }

    PersonalLexicon load(int limit) throws Exception {
        if (limit<1 || limit>HOT) throw new IllegalArgumentException();
        PersonalLexicon out=new PersonalLexicon();
        collect(out,"SELECT id,payload FROM word_data WHERE weight>0 ORDER BY weight DESC,id LIMIT ?",
                Integer.toString(limit));
        return out;
    }

    // Indexed and bounded even if the archive eventually holds millions of entries.
    PersonalLexicon nearby(QwertyCorrection.Language lang,String keys) throws Exception {
        return nearby(lang,keys,null);
    }

    PersonalLexicon nearby(QwertyCorrection.Language lang,String keys,String flick) throws Exception {
        PersonalLexicon out=new PersonalLexicon(false);
        if(flick!=null) {
            PersonalLexicon.Row selected=find(PersonalLexicon.SWIPE+":"+lang.ordinal()+":"+flick);
            if(selected!=null)out.publish(selected);
        }
        if (keys==null || keys.length()<3) return out;
        PersonalLexicon.Row vote=flick!=null ? null : find(PersonalLexicon.TAP+":"+lang.ordinal()+":"+keys);
        if (vote!=null) out.publish(vote);
        collect(out,"SELECT id,payload FROM word_data WHERE head=? ORDER BY weight DESC LIMIT "+NEAR,
                band(lang,keys,true));
        collect(out,"SELECT id,payload FROM word_data WHERE tail=? ORDER BY weight DESC LIMIT "+NEAR,
                band(lang,keys,false));
        return out;
    }

    @Override public void close() { db.close(); }
}
