# SPDX-License-Identifier: GPL-3.0-or-later
"""Build neutral lists of spelling variants and regional conversational forms.

Additional spoken-form counts from 国立国語研究所『方言談話資料』全10巻
https://mmsrv.ninjal.ac.jp/hogendanwa_siryo/index.html
CC BY 4.0 https://creativecommons.org/licenses/by/4.0/
Only isolated kana tokens recurring across transcripts, transformed to hiragana.
No audio, transcripts, speaker metadata or geographical weights in the app.
"""
from pathlib import Path
import collections,hashlib,re,sys,zipfile,urllib.request
ROOT=Path(__file__).parent
TARGET=ROOT.parent/'extensions/panta-extension/src/main/java/dev/mozkey/bridge'
DIGESTS="""a5224b6a40c3d965558cb60a0ae612ad389290a018118e1f13207c88adf41d5f
66125e6789806ed98895b74e89f8268e0b6f2203cc4fde74cc7f7d5b9c67b4d4
9e32b83d6dac1e75e22884b6797ec908deff9db8799c7b63ae220c068bdae31f
9cb4c6f5b4d798f49083e288259f6cf858cf54d586f0a0b4d6a5f20568603e3b
d46b9c0aac7edcde0e65fb7ddfe6000ff38a112d8365903feb9b9b62ffb191c9
c7bdafcc832418dac31dbf20bfa308828566571373170796b0b3df3bcb16c982
245d7a628c894564c8967245ecc13a9fd6e80c978a2d9791779cce88f85fcbea
fe6b5e1a0d948aaa46c901d216ea328124d78ea7b67f54c0ff5ec2156d807811
c3d9621ad00b3904cc4110d011fcefa24811bcdefe98af190105e3497da6c628
c17b168755438c7fff7ba011f40ee03ddd6ed272db7545f05cd9ea6bffccecb6""".split()

# Conservative grammar filter. Omit isolated short fillers, names, numbers,
# bracketed summaries, editorial notes and ambiguous transcription symbols.
END=re.compile(r'(ども|けんど|けんども|っちゃ|とる|よる|ちょる|とった|っとった|しよった|やで|やけん|だけん|だけんど|じゃけん|やろ|やねん|やない|やろか|やから|やった|やったら|てんねん|やろう|へん|さかい|なはれ|やないか|なかと|かいな|ちゃう|やんか|おって|もんで|だがね|だっぺ|んだべ|だべ|だっけ|したっけ|だば|なはん|まんがな|いねえ|ねん|やけど|なかったべ|ござんす|してや|がな|んじゃ|じゃった|じゃろ|でなあ|やけ|やったん|じゃけえ|べな|やさかい|あかん|ほや|ちょった|でっか|なんだべ|はる|ねえか|だっちゃ|はった|けん|やったで|なんぼ|やったけ|やわ|ばい|しんさい|やし|もんじゃ|ますけ|ほんで|んだが|がんす|でっせ|してたん|やの|なあかん|だっせ|なあ|んだな|やな|ござります|まっせ|ですけ|いね|まへん|べさ|られん|ないけ|らん|せんかった|っぺ|なっせ|りゃあ|やなあ|やのう|やんな|んや|ねえべ|やったな|よるん|やったんや|やったんか|やがな|のう|やけえ|にゃあ|んにゃ|だっちゃ|なんだが|んかい|だべな|っすよ|あんべえ)ー?$')
START=re.compile(r'^(そいじゃ|そいでも|そいから|ほいで|ほいじゃ|せや|ほいだ|ほんな|ほーじゃ|ほや|ほだ|んだ|こげな|そげな|どげな|おらほ|なんぼ|まんず|どがん|ほんま|そない|こないな|あかん|もんじゃ|なして|おらん|なんじゃ|ちょっこ|ほんに|そーや|そーじゃ|ほんだ|あんだ|こっちゃ|あっちゃ|ばってん|なんちゅう|こりゃ|おめえ|わしら|むがす|なんし|してもろ)')
def spoken(folder):
    sites=collections.Counter()
    total=0
    for i,digest in enumerate(DIGESTS,1):
        p=folder/f'S0010_{i:02d}.zip'
        if not p.exists():
            raw=urllib.request.urlopen('https://mmsrv.ninjal.ac.jp/hogendanwa_siryo/data/'+p.name,timeout=40).read()
            if hashlib.sha256(raw).hexdigest()!=digest:raise ValueError('Dataset changed')
            p.write_bytes(raw)
        if hashlib.sha256(p.read_bytes()).hexdigest()!=digest:raise ValueError(p.name)
        with zipfile.ZipFile(p,metadata_encoding='cp932') as z:
            for name in z.namelist():
                b=name.split('/')[-1]
                if not re.fullmatch(r'(?:\d\d[Ⅰ-Ⅹ]+\D+\d*|\d\d\(\d+\)\d\d\D+)\.txt',b) or any(c in b for c in ['表題','解説','注','凡例']):continue
                tokens=set()
                for line in z.read(name).decode('cp932',errors='replace').splitlines():
                    if not re.match(r'^\d+\|[^|]*\|',line):continue
                    s=re.sub(r'\[\d+\]|［\d+］|〈|〉','',line.split('|')[2])
                    for k in re.split('[。、　 （）「」！？…]',s):
                        if not re.fullmatch('[ァ-ヶ][ァ-ヶー]{2,13}',k):continue
                        w=''.join(c if c=='ー' else chr(ord(c)-96) for c in k)
                        if re.search('[ぁぃぅぇぉゎー]{2}|[ぁぃぅぇぉゎ]ー|わたし|じぶん|おとこ|いちねん',w):continue
                        if START.search(w) or len(w)>=4 and END.search(w):tokens.add(w)
                if tokens:total+=1
                sites.update(tokens)
    # Transcript shorthand, counts, homophones of ordinary nouns and
    # unspecific standard endings are poor correction proposals by themselves.
    omit=set('いっけん おみやの おみやわ きょねん くさやの こどもー こんにゃ ごにんや さんかい さんども さんねん しょーばい しんじゃった じゅーごねん じゅーさんねん じんじゃ たいへん なおって なんかい なんしろ なんだっけ なんだな なんねん にさんねん ねんかい はたけん はやった ほんだ ほんだー まいねん まえねん まつやの らいねん ろくねん っだども やったら やったー なんだが なるんだが きたんだが きたんだな いっちゃ なんかしらん こりゃ あたらん そんねん あっですども もつぃども'.split())
    return {word for word,n in sites.items() if n>=2 and word not in omit}

def generated():
    forms=set()
    def combine(left,right):
        for x in left.split():
            for y in right.split():
                if len(x+y)>=4:forms.add(x+y)
    # Use compatible bases for each family of endings. These are spelling
    # candidates, never transformations between a dialect and Standard Japanese.
    combine('ほんま ほんと','やね やな やで やん やろ やわ やった やったん やったね かいな ですか ですわ にね それ')
    combine('せや そや そうや ほや ほうや','けど けどな なあ なぁ ろか ろな ねん ねんけど ねんな から からな からね んな ったん ったんや ったな ったね ったわ')
    combine('ほんまに めっちゃ めちゃくちゃ めっさ ほんま でら なまら ばり ぶち てげ こじゃんと いぎなり ぼっけえ がばい','すき うまい すごい かわいい たのしい うれしい さむい おいしい あつい おもしろい')
    combine('ばり えらい たいぎゃ わっぜ がばい まっこて','よか うまか うれしか あつか さむか')
    combine('でーじ しに いっぺー','まーさん ちゅらさん にふぇー にふぇーでーびる')
    forms.update('ちばりよーやー ちばりんどー なんくるないさぁ なんくるないさあ なんくるないさ ゆたしくうにげーさびら くわっちーさびたん はいさいぐすーよー'.split())
    combine('わから しら いか いけ でき たべ いわ み かえら つかわ かまわ かわら あか','んけど んの んのや んねん んかった んかったら んといて んやろ んのやけど んくて んよ んや んで んけん んから んがな んと んやね')
    combine('わから いか たべ いけ いわ み かえら つかわ しら かまわ かわら','へん へんよ へんな へんで へんねん へんかった へんかったわ へんやん へんし へんけど へんから')
    combine('しい でき きい みい','ひん ひんねん ひんかった ひんやん')
    combine('せえ けえ こお','へん へんねん へんかった へんやん')
    combine('どない どう どげん どがん どぎゃん','した したん しよう する すれば したら')
    combine('なん いまなん なに いまなに','しとる しとるん してん してはる してんの しとんの しとると しよっと しちょんの しよる しゆう しとんねん しとるだ しよると しょーるん しとーと しとうと しとっと しよっとね しちょるん しよんの')
    combine('いい うまい さむい あつい すごい かわいい めんこい おもしろい',
            'べ べさ っぺ ら ずら んだべ っしょ っしょや じゃん じゃんか じゃんね')
    combine('いい うまい さむい あつい すごい かわいい めんこい おもしろい だいじょうぶ ほんとう そう',
            'だべ だべさ だべな だべか だっぺ だんべ だがね だに だら')
    combine('んだ ほだ そうだ','べや べなあ べした べな べよ べね べさ っぺよ っぺな っぺね べか げんど げんちょ けんど っちゃ っちゃね')
    combine('ちゃう あかん ええ かまへん','ねんけど けどな んか で なあ やろか やんな')
    combine('せや すきや そうや','ねんけど けどな ろか んな で なあ ったら')
    combine('いく いける かえる くる する のむ おくる わかる たべる みる できる まつ おる ねる かう つかう はなす あそぶ',
            'んよ んやけど けんね けんが けえね んやな んやね んやで んかい んかいな んやん んだべ べか べな べや とよ とやろ とかい ばい っちゃ んちゃう んじゃけど けどな っしょ っしょや')
    combine('よか うまか さむか あつか すごか','ね ねえ ばい たい とよ とね とやろ けん けんね と っちゃ よ')
    combine('どこ いえ うち えき がっこう しごと まち','さいぐ さいく さいぐべ さいぐの さいった さきた')
    combine('いき かえり あそび まち し よみ たべ み おき かき ね のみ き かい はしり はなし つかい',
            'よるよ よるんよ よるけん よるが よるがよ よるとね よるで よったん よったよ よったけん よるんや ゆうがや ゆうがやき ゆうで ゆうよ ゆうけど はった はるん はりますか はったん')
    for bases,endings in [('いっ かえっ まっ し たべ み ね はしっ つくっ おき かい き きい やっ つかっ わかっ',
             'とる とるで とるよ とるけん とるが とるがね とるんや とるんよ とるんじゃ とるけえ とったん とったよ とったで とったけん とったんや ちょる ちょるよ ちょるけん ちょるき ちょった ちょん ちゅう ちゅうき ちゅうが ちゅうがよ ちゅうで てはる てはった てへん てへんねん てんねんけど とうよ とうで てまう てもうた てもろた'),
            ('あそん のん よん ならん いそい とん すん','どる どるで どるよ どるけん どるんや どったん どったよ どるんよ どるけえ じょる じょるよ じょるけん じょった じゅう じゅうき じゅうが でんねん でへん でまう でもうた でくれん')]:
        combine(bases,endings)
    return forms

def expand():
    old=[x.split() for x in (ROOT/'regions.txt').read_text('utf8').splitlines()]
    new=[x.split() for x in (ROOT/'regions18.txt').read_text('utf8').splitlines()]
    assert len(old)==len(new)==47
    oldwords=set()
    added=set()
    for a,b in zip(old,new):
        assert a[0]==b[0] and len(a)==len(b)==21 and len(set(a[1:]+b[1:]))==40
        oldwords.update(a[1:]);added.update(b[1:])
    return oldwords,added-oldwords

def write(path,calibration=False):
    old,new=expand()
    phrases=spoken(path)-old-new
    patterns=generated()-old-new-phrases
    if not calibration:
        from dialect_conversation import more
        extra=more()-old-new-phrases-patterns
        print('Additional conversation forms',len(extra))
        patterns.update(extra)
    target=TARGET/'RegionalExpansion.java'
    body=['// SPDX-License-Identifier: GPL-3.0-or-later','// Generated by qwerty-tools/dialect_forms.py.',
          '// SPOKEN contains normalized isolated tokens from NINJAL, 方言談話資料, volumes 1–10.',
          '// CC BY 4.0 https://creativecommons.org/licenses/by/4.0/',
          '// https://mmsrv.ninjal.ac.jp/hogendanwa_siryo/index.html',
          'package dev.mozkey.bridge;','','final class RegionalExpansion {']
    size=0
    for name,items in [('ADDED',new),('SPOKEN',phrases),('FORMS',patterns)]:
        assert all(re.fullmatch('[ぁ-ゖー]{2,24}',s) for s in items)
        body.append('    static final String[] '+name+'={')
        w=sorted(items)
        for i in range(0,len(w),16):
            row=' '.join(w[i:i+16])
            body.append('        "'+row+'",')
            size+=len(row.encode())
        body.append('    };')
        print(name,len(items))
    body.append('    static final int BYTES='+str(size)+';')
    body+=['    private RegionalExpansion(){}','}','']
    target.write_bytes('\n'.join(body).encode())
    print('UTF-8 bytes',size,hashlib.sha256(target.read_bytes()).hexdigest())
if __name__=='__main__':
    work=Path(sys.argv[1]);work.mkdir(exist_ok=True,parents=True)
    write(work,'--calibration' in sys.argv)
