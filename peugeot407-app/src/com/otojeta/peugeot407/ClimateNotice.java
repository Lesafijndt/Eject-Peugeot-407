package com.otojeta.peugeot407;

import java.util.*;
import com.otojeta.peugeot407.ClimatePanel.Model;

/** Summarise observations, never infer button presses or unknown off states. */
final class ClimateNotice {
    final String title,value;
    final int bars;
    ClimateNotice(String title,String value){this(title,value,-1);}
    ClimateNotice(String title,String value,int bars){this.title=title;this.value=value;this.bars=bars;}
    static boolean compact(int mode,boolean foreground,float speed){
        return mode==1 || (mode==0&&(!foreground||!Float.isFinite(speed)||speed>=3));
    }
    static String temp(String v){return v.replace(".0°","°").replace('.',',');}
    private static String step(String was,String now){
        return was.equals("—")?now:was+" → "+now;
    }
    private static String dist(int[] values,int start){
        StringJoiner on=new StringJoiner(" + ");
        String[] names={"Стекло","Лицо","Ноги"};
        for(int i=0;i<3;i++)if(values[i+start]==1)on.add(names[i]);
        return on.toString();
    }
    private static void flow(List<ClimateNotice> list,String title,int[] old,int[] now,int start){
        int diff=-1;
        boolean known=true;
        for(int i=start;i<start+3;i++){
            if(now[i]>=0&&old[i]!=now[i])diff=i;
            known&=now[i]>=0;
        }
        if(diff<0)return;
        String value=dist(now,start);
        if(!known)value=Model.names[6+diff-start]+(now[diff]==1?" · вкл":" · выкл");
        list.add(new ClimateNotice(title,value.isEmpty()?"Нет направлений":value));
    }
    static ClimateNotice between(Model old,Model m){
        ArrayList<ClimateNotice> list=new ArrayList<>();
        if(old!=null){
            for(int i:new int[]{9,10,2,4,5,3,1,0}){
                int v=m.state[i];
                if(v<0||old.state[i]==v)continue;
                String name=i==10?"Обогрев заднего стекла и зеркал":i==9?"Обдув лобового":i==3?"Зоны климата":Model.names[i];
                list.add(new ClimateNotice(name,i==3?(v==1?"MONO":"DUAL"):v==1?"Включено":"Выключено"));
            }
            boolean left=!m.left.equals("—")&&!old.left.equals(m.left);
            boolean right=!m.right.equals("—")&&!old.right.equals(m.right);
            if(left&&right)list.add(0,new ClimateNotice("Обе зоны",temp(m.left)+"  /  "+temp(m.right)));
            else if(left||right)list.add(0,new ClimateNotice(left?"Водитель":"Пассажир",
                step(temp(left?old.left:old.right),temp(left?m.left:m.right))));
            if(m.fan>=0&&old.fan!=m.fan){
                ClimateNotice fan=new ClimateNotice("Вентилятор",
                    (old.fan<0?"":old.fan+" → ")+m.fan+" из 8",m.fan);
                if(list.isEmpty()||list.get(0).title.equals("AUTO"))list.add(0,fan);else list.add(fan);
            }
            flow(list,m.split?"Водитель · поток":"Направление",old.state,m.state,6);
            flow(list,"Пассажир · поток",old.passenger,m.passenger,0);
            if(!m.power.equals("КЛИМАТ")&&!old.power.equals(m.power))
                list.add(0,new ClimateNotice("Климат",m.power.equals("ВКЛ")?"Включено":"Выключено"));
            if(m.strength>=0&&old.strength!=m.strength&&list.isEmpty())
                list.add(new ClimateNotice("Интенсивность",Integer.toString(m.strength)));
            if(list.isEmpty())return null;
            ClimateNotice first=list.get(0);
            if(list.size()==1)return first;
            ClimateNotice second=list.get(1);
            if(first.value.equals(second.value)&&(first.value.equals("Включено")||first.value.equals("Выключено"))){
                String pair=first.title+"  +  "+second.title;
                return pair.length()<=34?new ClimateNotice(pair,first.value):first;
            }
            String extra=second.value.equals("Включено")?" вкл":second.value.equals("Выключено")?" выкл":" "+second.value;
            String title=first.title+"  ·  "+second.title+extra;
            return title.length()<=34?new ClimateNotice(title,first.value,first.bars):first;
        }
        // First sample has no trustworthy previous position. Show current values without an arrow.
        if(m.state[9]==1)return new ClimateNotice("Обдув лобового","Включено");
        if(m.state[10]==1)return new ClimateNotice("Обогрев заднего стекла и зеркал","Включено");
        if(m.power.equals("ВЫКЛ"))return new ClimateNotice("Климат","Выключено");
        if(!m.left.equals("—")&&!m.right.equals("—"))
            return new ClimateNotice(m.fan<0?"Климат":"Климат  ·  вент. "+m.fan+"/8",temp(m.left)+"  /  "+temp(m.right));
        if(!m.left.equals("—"))return new ClimateNotice("Водитель",temp(m.left));
        if(!m.right.equals("—"))return new ClimateNotice("Пассажир",temp(m.right));
        if(m.fan>=0)return new ClimateNotice("Вентилятор",m.fan+" из 8",m.fan);
        if(m.state[3]>=0)return new ClimateNotice("Зоны климата",m.state[3]==1?"MONO":"DUAL");
        for(int i=0;i<m.state.length;i++)if(m.state[i]>=0)
            return new ClimateNotice(Model.names[i],m.state[i]==1?"Включено":"Выключено");
        return new ClimateNotice("Климат",m.power);
    }
}
