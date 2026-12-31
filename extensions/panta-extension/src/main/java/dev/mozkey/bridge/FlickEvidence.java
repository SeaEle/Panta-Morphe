// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import java.util.Arrays;

/** Ambiguity of the last strokes only. A key number and a competing direction
 * survive until the word ends; never coordinates, timings or a stored path. */
final class FlickEvidence {
    static final int MAX=24;
    private final int[] strokes=new int[MAX];
    private int count;
    void reset(){Arrays.fill(strokes,0);count=0;}

    // Up, down, left and right on the actual twelve-key grid.
    static int edge(int key,float x,float y) {
        int other=key;
        if(Math.max(Math.abs(x),Math.abs(y))<.325f)return -1;
        if(Math.abs(x)>Math.abs(y)){
            if(x>0 && key%3<2)other++;
            if(x<0 && key%3>0)other--;
        } else other+=y>0?3:-3;
        return other>=0 && other<12 && other!=key?other:-1;
    }
    static int fittedEdge(FitShape.Key[] keys,int key,float x,float y){
        FitShape.Key r=keys[key];
        float dx=x-r.x,dy=y-r.y;
        if(Math.abs(dx)<.25f*r.w && Math.abs(dy)<.25f*r.h)return -1;
        // Extrapolate away from the key's centre through the actual tilted
        // outline. The built-in hit test already knows its adjacent shapes.
        int other=FitShape.hit(keys,x+.45f*dx,y+.45f*dy);
        return key!=other && other<FitShape.KANA && other!=9 && other!=11?other:-1;
    }
    static int fittedStroke(int key,int other,FitShape.Key shape,int dir,float dx,float dy,float threshold){
        float length=(float)Math.hypot(dx,dy);
        int likely=dir+1,second=-1;
        if(length>=.65f*threshold){
            float degrees=FitShape.angle(dx,dy);
            if(dir<0){
                int pick=FitShape.pick(shape,degrees);
                if(pick>=0)second=pick+1;
            }else{
                int a=FitShape.pick(shape,FitShape.norm(degrees-15));
                int b=FitShape.pick(shape,FitShape.norm(degrees+15));
                if(a>=0 && a!=dir)second=a+1;
                else if(b>=0 && b!=dir)second=b+1;
                else if(length<1.36f*threshold)second=0;
            }
        }
        return (key+1)|((other+1)<<4)|((likely+1)<<8)|((second+1)<<12);
    }
    static int direction(float dx,float dy,boolean secondary) {
        boolean horizontal=Math.abs(dx)>=Math.abs(dy);
        return horizontal!=secondary ? (dx<0?1:3) : (dy<0?2:4);
    }
    static int stroke(int key,int other,float dx,float dy,float width,float height) {
        float u=(float)Math.hypot(dx,dy)/Math.max(1,Math.min(width,height));
        int likely=direction(dx,dy,false), second=-1;
        if(u<.11f)likely=0;
        else if(u<.26f){second=likely;likely=0;}
        else if(Math.min(Math.abs(dx),Math.abs(dy))>.51f*Math.max(Math.abs(dx),Math.abs(dy)))
            second=direction(dx,dy,true);
        else if(u<.53f)second=0;
        return (key+1)|((other+1)<<4)|((likely+1)<<8)|((second+1)<<12);
    }
    void add(int stroke) {
        if(count==MAX){System.arraycopy(strokes,1,strokes,0,MAX-1);count--;}
        strokes[count++]=stroke;
    }
    /** Align backwards; a modifier, multi-tap or a changed conversion can
     * invalidate the mapping. Do not guess before the unmatched boundary. */
    int[] snapshot(String text) {
        if(count==0)return null;
        int[] out=null;
        for(int i=text.length()-1,j=count-1;i>=0 && j>=0;i--,j--){
            int s=strokes[j];
            if(FlickKeys.key(text.charAt(i))!=(s&15)-1)break;
            if((s&0xf0f0)!=0) {
                if(out==null)out=new int[text.length()];
                out[i]=s;
            }
        }
        return out;
    }
    static int bonus(int stroke,char from,char to) {
        if(stroke==0 || from==to || FlickKeys.key(from)!=(stroke&15)-1)return 0;
        int target=FlickKeys.key(to);
        if(target!=FlickKeys.key(from))
            return target==((stroke>>4)&15)-1 && FlickKeys.dir(from)==FlickKeys.dir(to)?5:0;
        int a=((stroke>>8)&15)-1,b=(stroke>>>12)-1;
        int d=FlickKeys.dir(from),want=FlickKeys.dir(to);
        return a>=0 && b>=0 && (d==a && want==b || d==b && want==a)?4:0;
    }
}
