package com.otojeta.peugeot407;

import android.app.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import android.text.InputType;
import java.text.SimpleDateFormat;
import java.util.*;

/** Readable portrait/landscape analytics, backed by the same persisted TripEngine. */
public final class JourneyScreen {
    private JourneyScreen(){}
    public static void open(Activity activity){new Panel(activity).show();}
    private static final class Panel {
        final Activity a;final TripEngine engine;final JourneyLedger ledger;
        LinearLayout list;TextView rate,profile;String mode="current";
        boolean day;
        Panel(Activity a){day=CarExtras.day(a);this.a=a;engine=AppState.getInstance().getTripEngine();ledger=engine.journeyLedger();}
        TextView text(LinearLayout parent,String value,int size){TextView v=new TextView(a);v.setText(value);v.setTextColor(day?(size>=18?0xff923600:0xff302316):(size>=18?0xffffb15c:0xfff4eade));v.setTextSize(size);v.setPadding(12,8,12,8);parent.addView(v);return v;}
        void show(){
            ScrollView scroll=new ScrollView(a);LinearLayout root=new LinearLayout(a);root.setOrientation(1);root.setPadding(14,8,14,8);root.setBackgroundColor(day?0xfffcf7ed:0xff161615);scroll.addView(root);
            text(root,"Поездки и расход",24);
            rate=text(root,"",17);
            profile=text(root,"",14);
            Button settings=new Button(a);settings.setText("Цена дизеля и расход  ›");root.addView(settings);
            settings.setOnClickListener(v->settings());
            Button refuels=new Button(a);refuels.setText("Заправки и чеки  ›");root.addView(refuels);
            refuels.setOnClickListener(v->RefuelUi.openLogDialog(a));
            Spinner choice=new Spinner(a);String[] labels={"Текущая поездка","Последние километры","История поездок","По дням","По месяцам"};ArrayAdapter<String> adapter=new ArrayAdapter<>(a,android.R.layout.simple_spinner_dropdown_item,labels);choice.setAdapter(adapter);choice.setBackgroundColor(0xff363b43);root.addView(choice);list=new LinearLayout(a);list.setOrientation(1);root.addView(list);
            choice.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onNothingSelected(android.widget.AdapterView<?> p){}public void onItemSelected(android.widget.AdapterView<?> p,View v,int pos,long id){mode=new String[]{"current","rolling","trips","days","months"}[pos];render();}});
            AlertDialog dialog=new AlertDialog.Builder(a).setView(scroll).setPositiveButton("Готово",null).show();
            dialog.getWindow().setLayout(-1,-1);
            render();
            list.postDelayed(new Runnable(){public void run(){
                if(!dialog.isShowing())return;
                if(mode.equals("current")||mode.equals("rolling")||!rate.getText().toString().equals(DieselSync.label(a)))render();
                list.postDelayed(this,3000);
            }},3000);
        }
        EditText amount(LinearLayout root,String hint,double n){
            EditText field=new EditText(a);
            field.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
            field.setHint(hint);field.setHintTextColor(0xff999999);field.setTextColor(day?Color.BLACK:Color.WHITE);
            if(n>0)field.setText(FuelView.money(n));
            root.addView(field);return field;
        }
        void settings(){
            ScrollView scroll=new ScrollView(a);LinearLayout root=new LinearLayout(a);
            root.setOrientation(1);root.setPadding(22,12,22,18);root.setBackgroundColor(day?0xfffcf7ed:0xff161615);scroll.addView(root);
            text(root,"Дизель  /  Молдова",21);
            TextView info=text(root,DieselSync.label(a),16);
            Switch auto=new Switch(a);auto.setText("Автоцена ANRE");auto.setChecked(DieselSync.auto(a));
            auto.setTextColor(day?Color.BLACK:Color.WHITE);auto.setTextSize(17);root.addView(auto);
            text(root,"Максимальная цена стандартного дизеля. Обновляется через интернет магнитолы или через Eject на телефоне по Wi-Fi либо Bluetooth. Цена конкретной АЗС может отличаться.",14);
            EditText price=amount(root,"Вручную · MDL/л",engine.dieselPrice());
            price.setVisibility(auto.isChecked()?View.GONE:View.VISIBLE);
            auto.setOnCheckedChangeListener((v,on)->price.setVisibility(on?View.GONE:View.VISIBLE));
            text(root,"Расход без сигнала  /  л на 100 км",18);
            text(root,"Если поле пустое, оценка возможна только по среднему штатного маршрута от 1 до 9998 км. На пределе 9999 км это среднее исключено. Своя норма применяется только к пути без сигнала.",14);
            EditText norm=amount(root,"Своя норма · необязательно",CarExtras.prefs(a).getFloat("fuelNorm",0));
            AlertDialog dlg=new AlertDialog.Builder(a).setView(scroll).setNegativeButton("Отмена",null).setPositiveButton("Сохранить",null).show();
            dlg.getButton(-1).setOnClickListener(v->{
                double p=0,n=0;
                if(!auto.isChecked()){
                    try{p=Double.parseDouble(price.getText().toString().replace(',','.'));}catch(Exception ignored){}
                    if(!(p>0&&p<=1000)){price.setError("Укажи цену до 1000 MDL/л");return;}
                }
                if(!norm.getText().toString().trim().isEmpty()){
                    try{n=Double.parseDouble(norm.getText().toString().replace(',','.'));}catch(Exception ignored){}
                    if(!FuelView.usable(n)){norm.setError("От 1 до 50 л/100 км");return;}
                }
                CarExtras.prefs(a).edit().putFloat("fuelNorm",(float)n).apply();
                if(auto.isChecked())DieselSync.automatic(a,true);else DieselSync.manual(a,p);
                dlg.dismiss();render();
            });
        }
        void stats(String heading,JourneyLedger.Stats s){
            text(list,heading,19);
            double price=engine.dieselPrice();
            FuelView.Total t=FuelView.get(a,1).total(s);
            String costKm=price>0&&s.km>=0.05&&Double.isFinite(t.liters)&&!t.partial?" · "+t.mark()+FuelView.money(price*t.liters/s.km)+" MDL/км":"";
            text(list,String.format(Locale.ROOT,"%.1f км · %s л/100 км · %s\nСтоимость %s%s\nСигнал топлива на %.1f из %.1f км · %.0f мин в пути\nСтоянка %.0f мин · топливо на стоянке %s л",s.km,t.rate(),t.volume(),t.cost(price),costKm,s.covered,s.km,s.seconds/60,s.idleSeconds/60,s.idleKnownSeconds>0?JourneyLedger.num(s.idleFuel):"—"),15);
        }
        void render(){list.removeAllViews();
            rate.setText(DieselSync.label(a));
            FuelView ref=FuelView.get(a,1);
            profile.setText(FuelView.usable(ref.reference)?"≈  "+FuelView.fmt(ref.reference)+" л/100 км · "+ref.label+" · для участков без сигнала":
                "Только замеры · "+ref.label+" · без оценки пропусков");
            if(mode.equals("current")){stats("Текущая поездка",ledger.current());text(list,"Новая поездка после 30 минут стоянки. Расход на стоянке учитывается только при наличии сигнала.",13);}
            else if(mode.equals("rolling")){for(int km:new int[]{10,50,100,500,1000})stats("Последние "+km+" км",ledger.window(km));text(list,"До накопления дистанции показывается доступная часть окна. На границе окна значения распределяются пропорционально участку.",13);}
            else if(mode.equals("trips")){List<JourneyLedger.Stats> trips=ledger.history();if(trips.isEmpty())text(list,"Поездок пока нет",18);else{Chart chart=new Chart(a,trips,ref);chart.setBackgroundColor(0xff1c1d20);list.addView(chart,new LinearLayout.LayoutParams(-1,180));int n=0;for(JourneyLedger.Stats s:trips){stats(new SimpleDateFormat("dd.MM.yyyy HH:mm",Locale.getDefault()).format(new Date(s.start)),s);if(++n==100)break;}if(trips.size()>100)text(list,"На экране последние 100 поездок. Всего хранится до 500.",13);}}
            else{Map<String,JourneyLedger.Stats> groups=ledger.groups(mode.equals("months"));for(Map.Entry<String,JourneyLedger.Stats> e:groups.entrySet())stats(e.getKey(),e.getValue());text(list,"Группировка по дате начала поездки. Итоги включают сохранённые последние 500 поездок.",13);}
            text(list,"≈ — оценка. Стоимость всех поездок пересчитывается по выбранной сейчас цене. Измеренные данные хранятся отдельно.",13);
        }
    }
    private static final class Chart extends View {
        final List<JourneyLedger.Stats> trips;final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final FuelView ref; Chart(Activity a,List<JourneyLedger.Stats> list,FuelView ref){super(a);this.ref=ref;trips=new ArrayList<>(list.subList(0,Math.min(20,list.size())));Collections.reverse(trips);}
        protected void onDraw(Canvas c){super.onDraw(c);p.setColor(0xffffb15c);p.setTextSize(26);c.drawText("л/100 км · янтарный — весь путь, серый — неполные данные",12,30,p);float base=getHeight()-28,h=getHeight()-72,max=1;for(JourneyLedger.Stats s:trips)if(Double.isFinite(ref.total(s).average))max=Math.max(max,(float)ref.total(s).average);float step=(getWidth()-24f)/Math.max(1,trips.size());for(int i=0;i<trips.size();i++){JourneyLedger.Stats s=trips.get(i);float x=12+i*step;if(Double.isFinite(ref.total(s).average)){p.setColor(s.complete()?0xffffa444:0xff8994a3);c.drawRect(x,base-(float)(ref.total(s).average/max)*h,x+Math.max(2,step-4),base,p);}else{p.setColor(Color.GRAY);c.drawLine(x,base-3,x+step-4,base-3,p);}}p.setColor(Color.LTGRAY);p.setTextSize(20);c.drawText("раньше                                      сейчас",12,getHeight()-4,p);}
    }
}
