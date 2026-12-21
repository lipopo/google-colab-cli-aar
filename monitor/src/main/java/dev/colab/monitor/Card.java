package dev.colab.monitor;

import android.graphics.*;
import org.json.*;
import java.util.*;

/** The dashboard and launcher use the same fixed design coordinates. */
final class Card {
    static final int ORANGE=0xffe06d00, WARM=0xfffff3e6, TEXT=0xff5a5a66,
        MUTED=0xff8e8e99, LINE=0xffe5e6eb, PAGE=0xfff7f8fa, WHITE=Color.WHITE;
    final int width,height;
    final Reading r;
    final Canvas canvas;
    final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    final Bitmap bitmap;

    Card(Reading reading,int size,float density) {
        r=reading;
        width=size==0?166:348;
        height=size==2?350:166;
        float scale=Math.min(2.5f,density);
        bitmap=Bitmap.createBitmap(Math.round(width*scale),Math.round(height*scale),Bitmap.Config.ARGB_8888);
        canvas=new Canvas(bitmap);
        canvas.scale(scale,scale);
        draw(size);
    }
    void rect(float x,float y,float w,float h,float radius,int color) {
        p.setColor(color);
        canvas.drawRoundRect(x,y,x+w,y+h,radius,radius,p);
    }
    void label(String text,float x,float base,float size,int color,boolean bold,float max) {
        p.setTextSize(size);
        p.setTypeface(bold?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
        p.setColor(color);
        if(p.measureText(text)>max) {
            p.setTextSize(Math.max(10,size*max/p.measureText(text)));
            if(p.measureText(text)>max)
                text=text.substring(0,p.breakText(text,true,max-p.measureText("…"),null))+"…";
        }
        canvas.drawText(text,x,base,p);
    }
    void badge(String text,int x,int y,int w,int bg) {
        rect(x,y,w,21,8,bg);
        label(text,x+7,y+15,11,TEXT,true,w-13);
    }
    void draw(int size) {
        boolean small=size==0, large=size==2;
        int edge=r.low()?ORANGE:LINE;
        rect(0,0,width,height,25,edge);
        rect(1,1,width-2,height-2,24,WHITE);
        Path clip=new Path();
        clip.addRoundRect(1,1,width-1,height-1,24,24,Path.Direction.CW);
        canvas.clipPath(clip);
        p.setStrokeWidth(3.4f);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(ORANGE);
        canvas.drawArc(16,15,29,28,42,276,false,p);
        canvas.drawArc(27,15,40,28,222,276,false,p);
        canvas.drawLine(27,26,32,17,p);
        p.setStrokeWidth(1.6f);
        p.setColor(TEXT);
        canvas.drawArc(width-31,15,width-18,28,40,295,false,p);
        canvas.drawLine(width-18,14,width-18,20,p);
        canvas.drawLine(width-18,20,width-23,20,p);
        p.setStyle(Paint.Style.FILL);
        label("Colab",46,27,15,TEXT,true,52);
        if(!r.signed) {
            label("登录 Google 账号",16,height/2-6,15,TEXT,true,width-32);
            label("查看余额和活动主机",16,height/2+15,12,TEXT,false,width-32);
            badge("打开应用登录  ↗",16,height-44,112,WARM);
            return;
        }
        String flag=r.flag();
        String stamp=r.stamp(r.usageAt>0?r.usageAt:r.hostsAt);
        boolean failed=r.data.has("usageError")||r.data.has("hostsError")||r.stale(r.usageAt)||r.stale(r.hostsAt);
        int ink=failed?MUTED:ORANGE;
        if(!small) {
            if(!flag.isEmpty()) badge(flag,147,11,60,failed?PAGE:WARM);
            label(stamp+" 更新",216,26,11,MUTED,false,94);
        }
        if(r.usageAt==0 && r.hostsAt==0) {
            label(flag.isEmpty()?"正在获取用量…":"暂未获取数据",16,74,16,TEXT,true,width-32);
            label("点右上角刷新",16,101,12,TEXT,false,width-32);
            return;
        }
        if(!small) {
            label("可用余额",17,51,12,TEXT,false,100);
            rect(153,48,1,39,0,LINE);
            rect(249,48,1,39,0,LINE);
            label("每小时消耗",167,54,12,TEXT,false,78);
            label("预计可用",262,54,12,TEXT,false,70);
            label(r.number("rate")+" CU",167,80,17,TEXT,true,76);
            label(r.estimate()+" 小时",262,80,17,TEXT,true,74);
        }
        float x=small?15:17, baseline=small?73:85;
        label(r.number("balance"),x,baseline,small?31:33,r.low()?ORANGE:TEXT,true,small?106:107);
        float end=x+Math.min(107,p.measureText(r.number("balance")));
        label("CU",Math.min(end+4,small?128:126),baseline,13,TEXT,false,24);
        if(small) {
            label(r.number("rate")+" CU / 小时",15,94,12,TEXT,false,136);
            label(r.count(),15,119,11,TEXT,false,71);
            if(flag.isEmpty()) label(stamp,94,119,11,MUTED,false,59);
            else {
                badge(flag,92,104,61,failed?PAGE:WARM);
                label(stamp,102,43,10,MUTED,false,51);
            }
        } else if(!large) {
            label(r.count(),17,111,12,TEXT,true,99);
            Map<String,Integer> counts=new LinkedHashMap<>();
            for(int i=0;i<r.hosts.length();i++)
                counts.merge(r.hosts.optJSONObject(i).optString("type"),1,Integer::sum);
            int i=0;
            for(String type:counts.keySet()) {
                if(i==3)break;
                badge(i==2 && counts.size()>3?"+"+(counts.size()-2)+" 类":type+" × "+counts.get(type),
                    332-73*Math.min(3,counts.size())+73*i++,96,69,type.equals("CPU")?PAGE:WARM);
            }
        } else {
            rect(17,99,314,1,0,LINE);
            label(r.count(),17,119,13,TEXT,true,190);
            label("查看全部 ›",268,119,12,TEXT,false,64);
            if(r.hosts.length()==0)
                label(r.hostsAt==0?"主机列表获取失败":"暂无活动主机",17,180,15,TEXT,true,300);
            for(int i=0;i<Math.min(2,r.hosts.length());i++) host(r.hosts.optJSONObject(i),130+79*i);
        }
        trend(large?62:small?41:46,ink);
    }
    void host(JSONObject h,int y) {
        String type=h.optString("type");
        rect(17,y,45,36,10,type.equals("CPU")?PAGE:WARM);
        label(type,24,y+23,13,TEXT,true,33);
        label(r.name(h),72,y+14,14,TEXT,true,164);
        label(Reading.drive(h),72,y+32,11,TEXT,false,158);
        label(r.kernel(h),254,y+21,11,TEXT,false,76);
        if(r.metrics) {
            boolean gpu=h.has("gpu");
            meter(gpu?"GPU":"CPU",h.optDouble(gpu?"gpu":"cpu"),17,y+51,ORANGE);
            meter("内存",h.optDouble("ram"),181,y+51,MUTED);
        } else label("硬件采样已关闭",17,y+56,11,MUTED,false,220);
    }
    void meter(String title,double v,int x,int y,int color) {
        label(title,x,y,11,TEXT,false,55);
        label(Double.isNaN(v)?"—":Math.round(v)+"%",x+114,y,11,TEXT,false,36);
        rect(x,y+5,150,4,2,LINE);
        if(v>0) rect(x,y+5,(float)Math.min(150,v*1.5),4,2,color);
    }
    void trend(int h,int ink) {
        long now=System.currentTimeMillis(),start=now-Reading.WINDOW;
        double max=0;
        for(int i=0;i<r.points.length();i++) {
            JSONArray a=r.points.optJSONArray(i);
            if(a.optLong(0)>=start) max=Math.max(max,a.optDouble(1));
        }
        float lastX=-1,lastY=0;
        long previous=0;
        p.setStrokeWidth(1.8f);
        LinearGradient fill=new LinearGradient(0,height-h,0,height,ink&0x00ffffff|0x47000000,
            ink&0x00ffffff|0x08000000,Shader.TileMode.CLAMP);
        int n=0;
        for(int i=0;i<r.points.length();i++) {
            JSONArray a=r.points.optJSONArray(i);
            long t=a.optLong(0);
            if(t<start||t>now)continue;
            n++;
            float x=4+(width-21)*(float)(t-start)/Reading.WINDOW;
            float y=height-10-(float)(Math.max(0,a.optDouble(1))/Math.max(.01,max))*(h-17);
            if(lastX>=0 && t-previous<(r.minutes*2+2)*60000L) {
                Path area=new Path();
                area.moveTo(lastX,lastY);area.lineTo(x,y);area.lineTo(x,height);area.lineTo(lastX,height);area.close();
                p.setShader(fill);canvas.drawPath(area,p);p.setShader(null);
                p.setColor(ink);canvas.drawLine(lastX,lastY,x,y,p);
            } else {p.setColor(ink);canvas.drawCircle(x,y,2,p);}
            previous=t;lastX=x;lastY=y;
        }
        if(n<2) label(n==0?"暂无趋势数据":"正在积累趋势数据",16,height-15,11,MUTED,false,width-52);
        if(n>0) {
            p.setColor((ink&0xffffff)|0x33000000);canvas.drawCircle(lastX,lastY,7,p);
            p.setColor(ink);canvas.drawCircle(lastX,lastY,3,p);
        }
    }
}
