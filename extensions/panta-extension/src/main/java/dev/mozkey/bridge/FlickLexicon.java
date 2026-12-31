// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import java.io.*;
import java.util.*;
import java.util.zip.InflaterInputStream;

/** Minimal acyclic word graph, flat primitive arrays. Only the worker loads it. */
final class FlickLexicon {
    final int[] nodes, arcs;
    final int offset;
    final int root;

    private FlickLexicon(int[] nodes,int[] arcs,int offset,int root) {
        this.nodes=nodes; this.arcs=arcs; this.offset=offset; this.root=root;
    }
    private static int[] read(DataInputStream in,int length) throws IOException{
        if(length<=0 || length>1_000_000) throw new IOException();
        int[] words=new int[length];
        byte[] block=new byte[16384];
        for(int col=0;col<4;col++){
            for(int start=0;start<length;start+=block.length){
                int n=Math.min(block.length,length-start);
                in.readFully(block,0,n);
                for(int i=0;i<n;i++)words[start+i]|=(block[i]&255)<<(8*col);
            }
        }
        return words;
    }
    private static FlickLexicon open(boolean ja) {
        try {
            byte[] zip=new byte[ja?FlickKanaData.BYTES:FlickLatinData.BYTES];
            int n=0;
            for(String chunk:ja ? FlickKanaData.chunks() : FlickLatinData.chunks()){
                byte[] part=Base64.getDecoder().decode(chunk);
                System.arraycopy(part,0,zip,n,part.length);
                n+=part.length;
            }
            try(DataInputStream in=new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(zip)))){
                if(n!=zip.length || in.readInt()!=0x464c4b31)throw new IOException();
                int count=in.readInt(),arcs=in.readInt();
                int[] state=read(in,count),edge=read(in,arcs);
                if(in.read()!=-1)throw new IOException();
                for(int e:state)if((e>>>11)+((e>>>4)&127)>arcs)throw new IOException();
                for(int a:edge)if((a>>>8)>=count)throw new IOException();
                return new FlickLexicon(state,edge,ja?0x3040:96,count-1);
            }
        } catch(IOException|RuntimeException unavailable){return null;}
    }
    private static final class Kana { static final FlickLexicon INDEX=open(true); }
    private static final class Latin { static final FlickLexicon INDEX=open(false); }
    static FlickLexicon get(boolean ja){return ja ? Kana.INDEX : Latin.INDEX;}

    // Regional forms and small mutable dictionaries are built separately.
    // A setting can exclude this graph completely, even for perfect matches.
    static FlickLexicon make(Collection<String> words,boolean ja,int tier) {
        String[] all=words.toArray(new String[0]);
        Arrays.sort(all);
        int total=1;
        for(String word:all)total+=word.length();
        int[] node=new int[total],edge=new int[total];
        int[] cursor={0,0};
        int offset=ja?0x3040:96;
        int root=fill(all,0,all.length,0,node,edge,cursor,tier,offset);
        return new FlickLexicon(Arrays.copyOf(node,cursor[0]),Arrays.copyOf(edge,cursor[1]),offset,root);
    }
    private static int fill(String[] words,int from,int end,int i,int[] states,int[] arcs,int[] cursor,int tier,int offset){
        int root=cursor[0]++,terminal=0;
        while(from<end && words[from].length()==i){from++;terminal=tier;}
        int first=cursor[1],count=0,prev=-1;
        for(int j=from;j<end;j++){
            int c=words[j].charAt(i);
            if(c!=prev){count++;prev=c;}
        }
        cursor[1]+=count;
        states[root]=(first<<11)|(count<<4)|terminal;
        while(from<end){
            int c=words[from].charAt(i),j=from+1;
            while(j<end && words[j].charAt(i)==c)j++;
            arcs[first++]=(fill(words,from,j,i+1,states,arcs,cursor,tier,offset)<<8)|(c-offset);
            from=j;
        }
        return root;
    }
    int tier(char[] word){
        int state=root;
        for(char c:word){
            state=next(state,c);
            if(state<0)return 0;
        }
        return nodes[state]&15;
    }
    int tier(String word){
        int state=root;
        for(int i=0;i<word.length();i++){
            state=next(state,word.charAt(i));
            if(state<0)return 0;
        }
        return nodes[state]&15;
    }
    int next(int state,char c){
        int s=nodes[state],l=s>>>11,r=l+((s>>>4)&127)-1,x=c-offset;
        while(l<=r){
            int m=(l+r)>>>1,e=arcs[m],k=e&255;
            if(x<k)r=m-1;
            else if(x>k)l=m+1;
            else return e>>>8;
        }
        return -1;
    }
}
