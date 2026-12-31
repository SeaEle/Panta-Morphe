// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import java.nio.ByteBuffer;
import java.util.Base64;

/** Candidate features also used to generate the synthetic training set. */
final class FlickRank {
    static final int DIM=26;
    static float[] features(FlickSearch s,int i) {
        float[] f=new float[DIM];
        String w=s.pool[i];
        int n=s.n,m=w.length(),tier=s.tiers[i],p=0,q=0;
        f[0]=s.ja?1:0; f[1]=n/12f; f[2]=n<=4?1:0; f[3]=s.distances[i]/12f;
        f[4]=tier==1?1:0;f[5]=tier==2?1:0;f[6]=tier>=3?1:0;f[7]=tier>=4?1:0;
        f[8]=s.regions[i]?1:0;f[9]=m==n?1:0;f[10]=m<n?1:0;f[11]=m>n?1:0;
        f[12]=Math.abs(m-n)==2?1:0;
        while(p<n && p<m && s.source[p]==w.charAt(p))p++;
        while(q<n && q<m && s.source[n-q-1]==w.charAt(m-q-1))q++;
        f[13]=p/(float)n;f[14]=q/(float)n;f[15]=p>0?1:0;f[16]=q>0?1:0;
        f[17]=p+q>=Math.min(m,n)?1:0;
        f[18]=s.number?1:0;
        if(m==n){
            int swaps=0;
            for(int j=0;j<n;j++){
                char a=s.source[j],b=w.charAt(j);
                if(a==b)continue;
                if(j>0 && a==w.charAt(j-1) && b==s.source[j-1])swaps++;
                if(FlickKeys.key(a)==FlickKeys.key(b))f[19]++;
                if(FlickKeys.dir(a)==FlickKeys.dir(b))f[20]++;
                if((FlickKeys.code(a)&127)==(FlickKeys.code(b)&127))f[21]++;
                f[22]++;
            }
            f[23]=swaps>0?1:0;
        }
        f[24]=s.distances[i]/(float)(n*3);
        f[25]=Math.min(1,s.size/12f);
        return f;
    }
    static final int BYTES=FlickRank12.BYTES+FlickRank32.BYTES+FlickRank64.BYTES;
    private final float[] weights;
    private final int width;
    private FlickRank(int width,String[] blocks) {
        this.width=width;
        ByteBuffer data=ByteBuffer.wrap(Base64.getDecoder().decode(blocks[0]));
        if(blocks.length!=1 || data.getInt()!=0x464c5231 || data.getInt()!=width)
            throw new IllegalArgumentException("Invalid keypad model");
        weights=new float[(DIM+1)*width+(width+1)*(width/2)+(width/2+1)];
        for(int i=0;i<weights.length;i++)weights[i]=data.getFloat();
        if(data.hasRemaining())throw new IllegalArgumentException("Unexpected model size");
    }
    private static final class Small {static final FlickRank M=new FlickRank(12,FlickRank12.chunks());}
    private static final class Normal {static final FlickRank M=new FlickRank(32,FlickRank32.chunks());}
    private static final class Large {static final FlickRank M=new FlickRank(64,FlickRank64.chunks());}
    private float infer(float[] features) {
        float[] h=new float[width];
        int p=0;
        for(int j=0;j<width;j++){
            float x=weights[p++];
            for(int k=0;k<DIM;k++)x+=features[k]*weights[p++];
            h[j]=Math.max(0,x);
        }
        int last=width*(DIM+1)+(width+1)*(width/2);
        float answer=weights[last++];
        for(int j=0;j<width/2;j++){
            float x=weights[p++];
            for(int k=0;k<width;k++)x+=h[k]*weights[p++];
            if(x>0)answer+=weights[last++]*x; else last++;
        }
        return Math.max(-8,Math.min(8,answer));
    }
    static float adjust(FlickSearch s,int i) {
        FlickRank model=s.lite ? Small.M : s.large ? Large.M : Normal.M;
        return model.infer(features(s,i));
    }
}
