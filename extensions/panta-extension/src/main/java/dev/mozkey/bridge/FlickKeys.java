// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import java.util.Locale;

/** Gboard's twelve-key planes. In each group: centre, left, up, right, down.
 * This is deliberately independent of the physical QWERTY neighbours. */
final class FlickKeys {
    static final String[] JA={"あいうえお","かきくけこ","さしすせそ","たちつてと","なにぬねの",
        "はひふへほ","まみむめも","や ゆ よ","らりるれろ","わをんー"};
    static final String[] EN={"","abc","def","ghi","jkl","mno","pqrs","tuv","wxyz"};
    private static final int[] CODES=new int[256];
    private static final char[][][] groups=new char[2][96][];
    private static final int[][] COST=new int[256][256];
    static {
        for(String[] plane:new String[][]{JA,EN}) for(int i=0;i<plane.length;i++)
            for(int j=0;j<plane[i].length();j++) {
                char ch=plane[i].charAt(j);
                if(ch!=' ') CODES[id(ch)]=((i==9 ? 10 : i)+1)*8+j;
            }
        variants("がぎぐげござじずぜぞだぢづでどばびぶべぼゔ","かきくけこさしすせそたちつてとはひふへほう",128);
        variants("ぱぴぷぺぽ","はひふへほ",256);
        variants("ぁぃぅぇぉっゃゅょゎゕゖ","あいうえおつやゆよわかけ",384);
        for(int k=0;k<2;k++){
            StringBuilder[] row=new StringBuilder[96];
            for(int i=0;i<row.length;i++)row[i]=new StringBuilder();
            for(char c=k==0?'a':'ぁ';c<=(k==0?'z':'ゖ');c++){
                int cell=code(c)&127;
                if(cell>0)row[cell].append(c);
            }
            if(k==1)row[code('ー')].append('ー');
            for(int i=0;i<row.length;i++)groups[k][i]=row[i].toString().toCharArray();
        }
        for(int i=0;i<10;i++) CODES['0'+i]=512+8*(i==0 ? 11 : i);
        for(int a=0;a<256;a++) for(int b=0;b<256;b++)
            COST[a][b]=a==b ? 0 : cost(CODES[a],CODES[b]);
    }
    static int id(char c){ return c=='ー' ? 225 : c>255 ? (c-0x3040)+128 : c; }
    private static void variants(String voiced,String base,int flag){
        for(int i=0;i<voiced.length();i++) CODES[id(voiced.charAt(i))]=CODES[id(base.charAt(i))]+flag;
    }
    static int code(char c){
        int i=id(c);
        return i<0 || i>=256 ? 0 : CODES[i];
    }
    static int key(char c){return ((code(c)&127)>>3)-1;}
    static int dir(char c){return code(c)&7;}
    static int costOf(char a,char b){return COST[id(a)][id(b)];}
    // A stem can become a different real word after an error. The ending by
    // itself cannot resolve this. Offer only a listed whole expression one
    // kana edit away; never preselect it. These checks depend on spelling,
    // not on any assumption that the two keyboard geometries are alike.
    static QwertyCorrection.Match listedVariant(RegionalJapanese region,String raw){
        KeyErrors.Picks picks=new KeyErrors.Picks();
        char[] buf=raw.toCharArray();
        for(int i=0;i<raw.length();i++){
            char current=raw.charAt(i);
            if(i==0 || raw.charAt(i-1)!=current){
                String shorter=raw.substring(0,i)+raw.substring(i+1);
                if(region.listed(shorter))picks.add(shorter,
                        i+1<buf.length && buf[i+1]==current?5:10);
            }
            if(i+1<buf.length && buf[i+1]!=current){
                buf[i]=buf[i+1];buf[i+1]=current;
                String swapped=new String(buf);
                if(region.listed(swapped))picks.add(swapped,7);
                buf[i+1]=buf[i];buf[i]=current;
            }
            int cell=code(current)&127;
            if(cell==0 || cell>=groups[1].length)continue;
            for(char letter:groups[1][cell]){
                if(letter==current)continue;
                buf[i]=letter;
                String changed=new String(buf);
                if(region.listed(changed))picks.add(changed,4);
                buf[i]=current;
            }
        }
        return picks.offer();
    }
    static boolean digit(char c){return c>='0' && c<='9';}
    private static char ascii(char c){
        return c>='Ａ' && c<='Ｚ'?(char)(c-0xfee0):KeyErrors.narrow(c);
    }
    static int distance(int a,int b){return Math.abs(a/3-b/3)+Math.abs(a%3-b%3);}
    static char[] shifted(char c,int offset,boolean ja){
        int from=key(c),to=from+offset;
        if(from<0 || to<0 || to>10 || distance(from,to)!=1 || digit(c))return null;
        char[] letters=groups[ja?1:0][(to+1)*8+dir(c)];
        return letters.length==0?null:letters;
    }
    private static int cost(int a,int b){
        if(a==0 || b==0)return 24;
        int u=((a&127)>>3)-1,v=((b&127)>>3)-1;
        int d=distance(u,v),da=a&7,db=b&7;
        if((a|b)>=512) return d==0 ? 7 : d==1 ? 12 : 60;
        int modifier=(a>>7)==(b>>7) ? 0 : 4;
        if(u==v) {
            if(da==db)return Math.max(4,modifier);
            if(da==0 || db==0)return 7+modifier;
            return (Math.abs(da-db)==2?10:8)+modifier;
        }
        int shift=d==1?8:Math.abs(u/3-v/3)==1 && Math.abs(u%3-v%3)==1?10:d==2?13:16;
        return shift+(da==db?0:4)+modifier;
    }

    /** Only mixed, ordinary draft words reach the search. Never map an arbitrary
     * identifier, a standalone number, or a whole sentence onto this grid. */
    static String normalize(String input,boolean ja){
        if(input==null || input.length()<3 || input.length()>24)return null;
        StringBuilder s=new StringBuilder();
        int nums=0;
        for(int i=0;i<input.length();i++){
            char c=ascii(input.charAt(i));
            if(digit(c)){
                if(i==0 || ++nums>1)return null;
            } else if(ja){
                if(c>='ァ' && c<='ヶ') c-=0x60;
                if((c<'ぁ'||c>'ゖ') && c!='ー' || code(c)==0)return null;
            } else {
                if(i==0 && c>='A' && c<='Z') c+=32;
                if(c<'a' || c>'z')return null;
            }
            s.append(c);
        }
        if(nums>0 && (s.length()<4 || digit(s.charAt(s.length()-1)) ||
                ja && KeyErrors.countExpression(input)))return null;
        return s.toString();
    }
    static String casing(String input,String candidate){
        if(Character.isUpperCase(ascii(input.charAt(0))) && candidate.charAt(0)<'ぁ')
            return candidate.substring(0,1).toUpperCase(Locale.ROOT)+candidate.substring(1);
        return candidate;
    }
    private FlickKeys(){}
}
