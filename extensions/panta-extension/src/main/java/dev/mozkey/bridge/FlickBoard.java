// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import android.graphics.RectF;
import android.view.MotionEvent;
import java.util.*;
import dev.mozkey.bridge.QwertyCorrection.Language;

/** Identify a labelled kana/ABC keypad in the keyboard's own views. The fitted
 * layout has already transformed the contact back to grid coordinates. */
final class FlickBoard {
    final Language language;
    final RectF box;
    final int cell,edge;
    final boolean backspace,boundary;
    final float x0,y0,dx,dy;
    private float x,y;
    private boolean tracking;

    private FlickBoard(boolean ja,RectF r,int key,float x,float y,boolean del,boolean end,
            float x0,float y0,float dx,float dy){
        this.x0=x0;this.y0=y0;this.dx=dx;this.dy=dy;
        language=ja?Language.JAPANESE:Language.ENGLISH;box=r;cell=key;this.x=x;this.y=y;
        edge=key<0?-1:FlickEvidence.edge(key,(x-r.centerX())/r.width(),(y-r.centerY())/r.height());
        backspace=del;boundary=end;
        tracking=key>=0 && key!=9;
    }
    int finish(MotionEvent e) {
        if(!tracking || e.getPointerCount()!=1)return 0;
        tracking=false;
        int shaped=FitKeyboard.flickHint(cell);
        int hint=shaped!=0?shaped:FlickEvidence.stroke(cell,edge,e.getX()-x,e.getY()-y,box.width(),box.height());
        x=y=0;
        return hint;
    }
    private static int label(String s,boolean ja) {
        // Mode switches such as アルファベット入力キーボード and かな入力キーボード
        // must never replace the あ / か anchors in a labelled keypad.
        if(s==null || s.isEmpty() || s.contains("キーボード"))return -1;
        if(ja){
            char c=s.charAt(0);
            if(c>='ァ' && c<='ヶ')c-=0x60;
            if(s.length()==1 || "行、 ,　".indexOf(s.charAt(1))>=0 ||
                    s.length()>=3 && s.charAt(1)>='ぁ' && s.charAt(1)<='ヶ')
                return "あかさたなはまやら".indexOf(c);
        } else {
            if(s.length()>32)return -1;
            char initial=KeyErrors.narrow(s.charAt(0));
            if(initial<'a'||initial>'z')return -1;
            if(s.charAt(0)!=initial || s.indexOf('　')>=0 || s.indexOf(' ')>=0){
                StringBuilder b=new StringBuilder();
                for(int j=0;j<s.length();j++){
                    char c=KeyErrors.narrow(s.charAt(j));
                    if(c!=' ' && c!='　')b.append(c);
                }
                String compact=b.toString();
                for(int j=1;j<FlickKeys.EN.length;j++)if(compact.equals(FlickKeys.EN[j]))return j;
                if(initial!=s.charAt(0))s=compact;
            }
            for(int i=1;i<FlickKeys.EN.length;i++){
                String letters=FlickKeys.EN[i];
                if(s.equals(letters) || s.length()==1 && s.charAt(0)==letters.charAt(0) ||
                   s.startsWith(letters+" ") || s.startsWith(letters+"、") ||
                   s.startsWith(letters+","))return i;
            }
        }
        return -1;
    }
    private static boolean delete(String name) {
        return name.equals("⌫") || name.equals("削除") || name.equals("後退") ||
            name.equals("バックスペース") || name.equals("delete") || name.equals("backspace") ||
            name.startsWith("削除、") || name.startsWith("backspace,");
    }
    static FlickBoard find(List<RectF> boxes,Map<RectF,String> labels,float x,float y){
        if(!Float.isFinite(x) || !Float.isFinite(y) || boxes.size()<12 || boxes.size()>39)return null;
        RectF hit=null;
        RectF[] kana=new RectF[9],latin=new RectF[9];
        for(RectF r:boxes){
            if(r.contains(x,y)){if(hit!=null)return null;hit=r;}
            String name=labels.get(r);
            int a=label(name,true),b=label(name,false);
            if(a>=0)kana[a]=r;
            if(b>=0)latin[b]=r;
        }
        if(hit==null)return null;
        for(boolean ja:new boolean[]{true,false}){
            RectF[] anchors=ja?kana:latin;
            // Fit the pitch to at least six anchors across rows and columns.
            // The side controls can be narrower, or split into two buttons.
            int count=0;
            float sx=0,sy=0,sxx=0,syy=0,sxr=0,syr=0,rx=0,ry=0;
            for(int i=0;i<9;i++)if(anchors[i]!=null){
                float col=i%3,row=i/3;
                RectF r=anchors[i];
                sx+=col;sy+=row;sxx+=col*col;syy+=row*row;
                sxr+=col*r.centerX();syr+=row*r.centerY();
                rx+=r.centerX();ry+=r.centerY();count++;
            }
            if(count<6 || count*sxx==sx*sx || count*syy==sy*sy)continue;
            float dx=(count*sxr-sx*rx)/(count*sxx-sx*sx),dy=(count*syr-sy*ry)/(count*syy-sy*sy);
            if(dx<=0 || dy<=0 || dx/dy<.5f || dx/dy>4f)continue;
            float x0=(rx-dx*sx)/count,y0=(ry-dy*sy)/count;
            boolean valid=true;
            for(int i=0;i<9;i++)if(anchors[i]!=null){
                RectF r=anchors[i];
                if(Math.abs(r.centerX()-x0-dx*(i%3))>.25f*dx ||
                   Math.abs(r.centerY()-y0-dy*(i/3))>.26f*dy ||
                   r.width()<dx*.5f || r.width()>dx*1.4f || r.height()<dy*.5f || r.height()>dy*1.4f)
                    valid=false;
            }
            if(!valid)continue;
            int col=Math.round((hit.centerX()-x0)/dx),row=Math.round((hit.centerY()-y0)/dy);
            if(row<0 || row>3 || col<0 || col>3 ||
                    Math.abs(hit.centerX()-x0-dx*col)>.42f*dx ||
                    Math.abs(hit.centerY()-y0-dy*row)>.43f*dy)return null;
            String name=labels.get(hit);
            if(name==null)return null;
            int k=row*3+col;
            boolean bs=col==3 && row==0 && delete(name);
            boolean sep=col==3 && (name.equals("空白") || name.startsWith("スペース") ||
                    Glide.enterLabel(name) || name.equals("space") || name.startsWith("space "));
            if(col==3 && !bs && !sep || col<3 && k<9 && anchors[k]!=hit ||
                    !ja && k>=9 && !bs && !sep && k!=11)return null;
            return new FlickBoard(ja,hit,col==3 || k==11?-1:k,x,y,bs,sep || k==11,x0,y0,dx,dy);
        }
        return null;
    }
}
