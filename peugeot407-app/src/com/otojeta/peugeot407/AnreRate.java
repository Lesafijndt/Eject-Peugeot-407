package com.otojeta.peugeot407;

import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.regex.*;
import java.math.BigDecimal;

/** Two effective dates in Chisinau. ANRE's chart is indexed by publication, not validity. */
final class AnreRate {
    static final ZoneId ZONE=ZoneId.of("Europe/Chisinau");
    static final DateTimeFormatter FORMAT=DateTimeFormatter.ofPattern("dd.MM.uuuu",Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
    static final Pattern DAY=Pattern.compile("\\d{2}\\.\\d{2}\\.\\d{4}");
    final LocalDate published, effective, expires;
    final int previous, next;
    AnreRate(LocalDate pub, LocalDate from, int before, int after){
        this(pub,from,before,after,nextBusinessDay(pub));
    }
    private static LocalDate nextBusinessDay(LocalDate pub){
        LocalDate day=pub.plusDays(1);
        while(day.getDayOfWeek()==DayOfWeek.SATURDAY || day.getDayOfWeek()==DayOfWeek.SUNDAY)
            day=day.plusDays(1);
        return day;
    }
    private AnreRate(LocalDate pub,LocalDate from,int before,int after,LocalDate end){
        if(end.isBefore(from)||end.isAfter(pub.plusDays(31)))throw new IllegalArgumentException();
        expires=end;
        if(!from.equals(pub.plusDays(1))||!valid(before)||!valid(after))throw new IllegalArgumentException();
        published=pub; effective=from; previous=before; next=after;
    }
    static boolean valid(int value){return value>=500&&value<=10000;}
    int price(LocalDate today){
        if(today.isBefore(published)||today.isAfter(expires))return 0;
        return today.isBefore(effective)?previous:next;
    }
    static int bani(String value){return new BigDecimal(value.replace(',','.')).movePointRight(2).intValueExact();}
    static String match(String text,String pattern){
        Matcher m=Pattern.compile(pattern,Pattern.DOTALL|Pattern.CASE_INSENSITIVE).matcher(text);
        if(!m.find())throw new IllegalArgumentException();
        return m.group(1);
    }
    static AnreRate parse(String page){
        String title=match(page,"<h[1-6][^>]*>\\s*(Prețul maxim de referință[^<]{1,230}aplicabil[^<]{1,100})<");
        Matcher d=DAY.matcher(title);
        if(!d.find())throw new IllegalArgumentException();
        LocalDate pub=LocalDate.parse(d.group(),FORMAT);
        if(!d.find())throw new IllegalArgumentException();
        LocalDate from=LocalDate.parse(d.group(),FORMAT);
        LocalDate end=d.find()?LocalDate.parse(d.group(),FORMAT):from;
        if(d.find())throw new IllegalArgumentException();
        String price=match(page,"href=\"(?:/)?motorina-3-3\"[^>]*>\\s*Motorină\\s*</a>\\s*</td>\\s*<td[^>]*>\\s*<strong>\\s*(\\d{1,3}[.,]\\d{2})\\s*</strong>");
        String data=match(page,"data\\[3\\]\\s*=\\s*(\\[\\s*\\[.{1,2048}?\\]\\s*\\])");
        Matcher pair=Pattern.compile("\\[\\s*(\\d{13})\\s*,\\s*(\\d{1,3}(?:\\.\\d{1,2})?)\\s*\\]").matcher(data);
        LocalDate last=null;
        int before=0,after=0;
        while(pair.find()){
            LocalDate date=Instant.ofEpochMilli(Long.parseLong(pair.group(1))).atZone(ZoneOffset.UTC).toLocalDate();
            if(last!=null&&!date.isAfter(last))throw new IllegalArgumentException();
            before=after;after=bani(pair.group(2));last=date;
        }
        if(!pub.equals(last)||after!=bani(price))throw new IllegalArgumentException();
        return new AnreRate(pub,from,before,after,end);
    }
    String pack(){return published.toEpochDay()+":"+previous+":"+next+
            (expires.equals(nextBusinessDay(published))?"":":"+expires.toEpochDay());}
    static AnreRate unpack(String wire){
        if(wire==null||!wire.matches("[0-9]{5}:[0-9]{3,5}:[0-9]{3,5}(?::[0-9]{5})?"))return null;
        String[] f=wire.split(":");
        LocalDate pub=LocalDate.ofEpochDay(Long.parseLong(f[0]));
        int a=Integer.parseInt(f[1]),b=Integer.parseInt(f[2]);
        LocalDate end=f.length==4?LocalDate.ofEpochDay(Long.parseLong(f[3])):nextBusinessDay(pub);
        if(end.isBefore(pub.plusDays(1))||end.isAfter(pub.plusDays(31)))return null;
        return valid(a)&&valid(b)?new AnreRate(pub,pub.plusDays(1),a,b,end):null;
    }
    boolean acceptAfter(AnreRate cached,LocalDate today){
        return price(today)>0 && (cached==null||cached.price(today)==0||published.isAfter(cached.published));
    }
}
