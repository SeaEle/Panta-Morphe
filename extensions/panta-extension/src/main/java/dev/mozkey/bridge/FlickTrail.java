// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import java.util.*;
import java.util.function.BooleanSupplier;

/** Trace key groups, not romaji. All coordinates are relative to the centres of
 * the keypad, never display positions. Only a tap on a result can insert text. */
final class FlickTrail {
    static final int LIMIT=192, POINTS=22;
    static final class Path {
        private final float[] x=new float[LIMIT],y=new float[LIMIT];
        private int points,mask,turns,last=-1,previous=-1;
        private float travelled;
        private boolean outside;
        final boolean ja;
        final int first;

        Path(boolean ja,int first){
            this.ja=ja;this.first=first;
            if(!cell(first))outside=true;
            else add(first%3,first/3);
        }
        boolean cell(int k){return ja ? k>=0 && k<=8 || k==10 : k>=1 && k<=8;}
        void add(float a,float b) {
            if(outside)return;
            if(points>=LIMIT || !Float.isFinite(a) || !Float.isFinite(b) ||
                    a<-.55f || b<-.55f || a>2.55f || b>(ja?3.55f:2.55f)){outside=true;return;}
            if(points>0){
                float step=length(a-x[points-1],b-y[points-1]);
                if(step<.055f)return;
                travelled+=step;
            }
            x[points]=a;y[points]=b;points++;
            int col=Math.round(a),row=Math.round(b);
            int k=row*3+col;
            if(col<0 || col>2 || !cell(k) || k==last || square(col-a,row-b)>.216f)return;
            if(previous>=0){
                int u=last%3-previous%3,v=last/3-previous/3,s=col-last%3,t=row-last/3;
                if(u*t!=v*s || u*s+v*t<0)turns++;
            }
            mask|=1<<k;previous=last;last=k;
        }
        boolean intentional(){
            return !outside && travelled>=2.05f && turns>0 && Integer.bitCount(mask)>=3 &&
                    travelled-length(x[points-1]-x[0],y[points-1]-y[0])>=.30f;
        }
        int endpoint(){
            if(!intentional())return -1;
            int col=Math.round(x[points-1]),row=Math.round(y[points-1]),k=row*3+col;
            return col>=0 && col<3 && cell(k) && square(col-x[points-1],row-y[points-1])<=.36f?k:-1;
        }
        private float sample(float[] outX,float[] outY){
            int j=0;float walked=0;
            for(int i=1;i<points;i++){
                float dx=x[i]-x[i-1],dy=y[i]-y[i-1],span=length(dx,dy);
                while(j<POINTS && j*travelled/(POINTS-1)<=walked+span){
                    float f=(j*travelled/(POINTS-1)-walked)/span;
                    outX[j]=x[i-1]+dx*f;outY[j]=y[i-1]+dy*f;j++;
                }
                walked+=span;
            }
            while(j<POINTS){outX[j]=x[points-1];outY[j]=y[points-1];j++;}
            return travelled;
        }
    }

    private final float[] x=new float[POINTS],y=new float[POINTS],near=new float[11];
    private final float[] span=new float[24];
    private final int[] route=new int[24];
    private final char[] word=new char[24];
    private final String[] suggestions=new String[4];
    private final float[] scores={.39f,.40f,.41f,.42f};
    private final int start,end;
    private final float travelled;
    private final BooleanSupplier invalid;
    private boolean regional;
    int visits;
    private int left;
    private static float square(float a,float b){return a*a+b*b;}
    private static float length(float a,float b){return (float)Math.sqrt(square(a,b));}
    private static final float[] SPANS=new float[121];
    static{
        for(int a=0;a<=10;a++)for(int b=0;b<=10;b++)SPANS[a*11+b]=length(a%3-b%3,a/3-b/3);
    }
    private FlickTrail(Path trail,BooleanSupplier invalid){
        this.invalid=invalid;start=trail.first;end=trail.endpoint();
        travelled=trail.sample(x,y);
        Arrays.fill(near,99f);
        for(int key=0;key<=10;key++){
            float a=key%3,b=key/3;
            for(int j=1;j<POINTS;j++){
                float u=x[j]-x[j-1],v=y[j]-y[j-1];
                float along=Math.min(1,Math.max(0,((a-x[j-1])*u+(b-y[j-1])*v)/(square(u,v)+.000001f)));
                near[key]=Math.min(near[key],square(x[j-1]+along*u-a,y[j-1]+along*v-b));
            }
        }
    }
    private boolean stopped(){return invalid!=null && invalid.getAsBoolean();}
    static String[] decode(Path path,boolean dialect,String[] learned,BooleanSupplier invalid){
        if(path==null || path.endpoint()<0 || path.travelled>40)return null;
        FlickTrail t=new FlickTrail(path,invalid);
        if(learned!=null)for(int i=0;i<learned.length;i++){
            if((i&63)==0 && t.stopped())return null;
            t.personal(learned[i]);
        }
        if(path.ja && dialect){
            t.regional=true;t.left=26000;
            t.words(FlickSearch.regionIndex());
        }
        t.regional=false;t.left=130000;
        t.words(FlickLexicon.get(path.ja));
        if(t.stopped() || t.suggestions[0]==null || t.scores[0]>.32f)return null;
        int n=1;
        while(n<4 && t.suggestions[n]!=null && t.scores[n]<=t.scores[0]+.145f)n++;
        return Arrays.copyOf(t.suggestions,n);
    }
    private void words(FlickLexicon lex){
        if(lex!=null && !stopped())walk(lex,lex.root,0,0,0);
    }
    private void walk(FlickLexicon lex,int node,int i,float dist,float bound){
        int spec=lex.nodes[node],a=spec>>>11,b=a+((spec>>>4)&127);
        for(;a<b && left>0;a++){
            if((++visits&511)==0 && stopped()){left=0;return;}
            left--;
            int arc=lex.arcs[a],child=arc>>>8;
            char c=(char)(lex.offset+(arc&255));
            int k=FlickKeys.key(c);
            if(k<0 || i==0 && k!=start || near[k]>.80f)continue;
            float part=i==0?0:SPANS[route[i-1]*11+k],d=dist+part,h=bound+near[k];
            if(d>travelled*1.6f+1 || h>.35f*(i+1))continue;
            word[i]=c;route[i]=k;span[i]=part;
            int tier=lex.nodes[child]&15;
            if(k==end && i>=2 && tier!=0 && (tier!=1 || i>=4) && d>=travelled*.59f)
                score(i+1,d,h,tier,false);
            if(i<23)walk(lex,child,i+1,d,h);
        }
    }
    private void personal(String s) {
        if(s.length()<3 || s.length()>24)return;
        float d=0,h=0;
        for(int i=0;i<s.length();i++){
            char c=s.charAt(i);
            int k=FlickKeys.key(c);
            if(k<0 || i==0 && k!=start || near[k]>.80f || FlickKeys.digit(c))return;
            word[i]=c;route[i]=k;
            d+=span[i]=i==0?0:SPANS[route[i-1]*11+k];h+=near[k];
        }
        if(route[s.length()-1]==end && d>=travelled*.59f)score(s.length(),d,h,4,true);
    }
    private void score(int n,float dist,float bound,int tier,boolean personal){
        if(dist<=0 || n>3*dist+3)return;
        int j=0,same=0;
        float sum=0,walked=0;
        for(int i=1;i<n;i++){
            if(span[i]<=0){same++;continue;}
            int a=route[i-1],b=route[i];
            while(j<POINTS && j*dist/(POINTS-1)<=walked+span[i]+.00001f){
                float f=(j*dist/(POINTS-1)-walked)/span[i];
                float u=a%3+(b%3-a%3)*f,v=a/3+(b/3-a/3)*f;
                sum+=square(x[j]-u,y[j]-v);
                if(sum>POINTS*.43f)return;
                j++;
            }
            walked+=span[i];
        }
        if(j<POINTS)return;
        float ratio=1-dist/travelled;
        float score=sum/POINTS+.35f*ratio*ratio+.18f*bound/n+.006f*same+
                (personal?-.012f:regional?.032f:tier==4?0:tier==3?.030f:tier==2?.060f:.104f);
        if(score>scores[3])return;
        String s=new String(word,0,n);
        if(regional && !RegionalJapanese.INSTANCE.listed(s))score+=.022f;
        int insert=4,limit=3;
        for(int i=0;i<4;i++){
            if(s.equals(suggestions[i])){
                if(score>=scores[i])return;
                limit=i;
            }
            if(insert==4 && (score<scores[i] || score==scores[i] &&
                    (suggestions[i]==null || s.compareTo(suggestions[i])<0)))insert=i;
        }
        if(insert>limit)return;
        for(int i=limit;i>insert;i--){suggestions[i]=suggestions[i-1];scores[i]=scores[i-1];}
        suggestions[insert]=s;scores[insert]=score;
    }
}
