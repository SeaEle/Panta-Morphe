// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import java.util.Arrays;

/**
 * Rebuild a small aggregate from explicit, already stored decisions. One vote
 * per distinct source, regardless of repeated confirmations. The snapshots
 * are immutable. No new fields, coordinates or sequences are written to disk.
 */
final class TapPatterns {
    private static final int WIDTH=26*26, AFTER=0, BEFORE=WIDTH, SWAP=2*WIDTH;
    static final int BASE=RomanNet.ALPHABET.length()*26;
    private static final int DOUBLE=3*WIDTH, CELLS=4*WIDTH;
    private int[] counts;

    // Two printable letters only, never a number or an unknown spelling.
    private static int pair(char x,char y) { return 26*(x-'a')+(y-'a'); }

    // Return true for an exact transposition as well, to prevent double
    // counting it as two unrelated adjacent key substitutions.
    boolean update(String input,String target,int sign) {
        int n=input.length();
        if(n<5 || n>24 || target==null || target.length()<n || target.length()>n+2) return false;
        for(int i=0;i<target.length();i++) {
            if(target.charAt(i)<'a'||target.charAt(i)>'z'||
                    i<n && (input.charAt(i)<'a'||input.charAt(i)>'z'))return false;
        }
        int at=0;
        while(at<n && input.charAt(at)==target.charAt(at)) at++;
        if(at==n) return false; // Never complete an unfinished ending.
        char x=input.charAt(at),y=target.charAt(at);
        if(n==target.length()) {
            if(at+1>=n || input.charAt(at+1)!=y || target.charAt(at+1)!=x ||
                    !input.regionMatches(at+2,target,at+2,n-at-2))return false;
            if(counts==null)counts=new int[CELLS];
            counts[SWAP+pair(x,y)]+=sign;
        } else if(target.length()==n+2) {
            // Only one unambiguous interior two-key skip. Moving the gap one
            // position to the left must not produce the same input. The
            // common prefix ends at x!=y, excluding a shift to the right.
            char second=target.charAt(at+1);
            if(at==0 || y==second || input.charAt(at-1)==second ||
                    !input.regionMatches(at,target,at+2,n-at))return false;
            if(counts==null)counts=new int[CELLS];
            counts[DOUBLE+pair(y,second)]+=sign;
        } else {
            // Repeats and the Japanese double-N boundary are ambiguous.
            if(at==0 || y=='n' || input.charAt(at-1)==y ||
                    !input.regionMatches(at,target,at+1,n-at))return false;
            if(counts==null)counts=new int[CELLS];
            counts[AFTER+pair(input.charAt(at-1),y)]+=sign;
            counts[BEFORE+pair(x,y)]+=sign;
        }
        return true;
    }

    float[] snapshot(float[] plain) {
        if(counts==null)return plain;
        float[] result=plain;
        for(int i=0;i<CELLS;i++) {
            int n=counts[i];
            if(n<2)continue;
            int length=BASE+(i>=DOUBLE?CELLS:DOUBLE);
            if(result==null)result=new float[length];
            else if(result.length<length)result=Arrays.copyOf(result,length);
            result[BASE+i]=(float)Math.min(3,1.35*Math.log1p(n));
        }
        return result;
    }

    static boolean active(float[] b) {
        return b!=null && (b.length==BASE+DOUBLE || b.length==BASE+CELLS);
    }

    static boolean hasDouble(float[] b) {return b!=null && b.length==BASE+CELLS;}

    static float skippedPair(String keys,long code,float[] b) {
        if(!hasDouble(b))return 0;
        // The last edit is in the low bits. Check the two insertions
        // shared a gap and restore the original order of the letters.
        int previous=-1;
        char second=0;
        while(code!=0) {
            int op=(int)(code>>>10)&7,pos=(int)(code>>>5)&31;
            char y=(char)('a'+(code&31));
            code>>>=13;
            if(op!=2) {previous=-1;continue;}
            if(previous==pos && pos>0 && pos<keys.length() && keys.charAt(pos)!=y &&
                    keys.charAt(pos-1)!=second) return b[BASE+DOUBLE+pair(y,second)];
            second=y;previous=pos;
        }
        return 0;
    }

    // Pack at most three edit descriptions, not the tapped text. The ranker
    // retains these only while processing the current composition.
    static long edits(int[] type,int[] pos,int[] target,int count) {
        long code=0;
        for(int j=0;j<count;j++) if(type[j]==2 || type[j]==4)
            code=(code<<13)|(type[j]<<10)|(pos[j]<<5)|target[j];
        return code;
    }

    static float evidence(String keys,long code,float[] b) {
        float best=0;
        while(code!=0) {
            int op=(int)(code>>>10)&7,i=(int)(code>>>5)&31;
            char y=(char)('a'+(code&31));
            code>>>=13;
            if(i>=keys.length())continue;
            char x=keys.charAt(i);
            if(op==4) best=Math.max(best,b[BASE+SWAP+pair(x,y)]);
            if(op==2 && i>0 && x!=y && keys.charAt(i-1)!=y) {
                float l=b[BASE+AFTER+pair(keys.charAt(i-1),y)],r=b[BASE+BEFORE+pair(x,y)];
                best=Math.max(best,Math.max(l,r)+.25f*Math.min(l,r));
            }
        }
        return best;
    }
}
