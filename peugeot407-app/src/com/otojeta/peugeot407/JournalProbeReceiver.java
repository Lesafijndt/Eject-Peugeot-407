package com.otojeta.peugeot407;

import android.content.*;
import android.content.pm.*;
import android.os.SystemClock;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Check one temporary marker written by ADB under another UID. Never return any log contents. */
public final class JournalProbeReceiver extends BroadcastReceiver {
    private static final String PERMISSION="android.permission.READ_LOGS";
    private static volatile String group;
    private static volatile String recent="";
    private static volatile long tested=-1;
    static String state(){
        long age=SystemClock.elapsedRealtime()-tested;
        return tested>=0&&age>=0&&age<300000?recent:"";
    }
    static String member(String line,int gid){
        if(gid<0||line==null||!line.startsWith("Groups:"))return "?";
        for(String item:line.substring(7).trim().split("\\s+"))
            if(item.equals(Integer.toString(gid)))return "1";
        return "0";
    }
    static String logGroup(){
        if(group!=null)return group;
        try(BufferedReader r=new BufferedReader(new FileReader("/proc/self/status"))){
            int gid=android.os.Process.getGidForName("log");
            for(String line;(line=r.readLine())!=null;)if(line.startsWith("Groups:"))return group=member(line,gid);
        }catch(IOException|RuntimeException ignored){}
        return group="?";
    }
    static String permissionFlag(Context c){
        try{
            PackageInfo p=c.getPackageManager().getPackageInfo(c.getPackageName(),PackageManager.GET_PERMISSIONS);
            for(int i=0;i<p.requestedPermissions.length;i++)if(PERMISSION.equals(p.requestedPermissions[i]))
                return (p.requestedPermissionsFlags[i]&PackageInfo.REQUESTED_PERMISSION_GRANTED)!=0?"1":"0";
        }catch(PackageManager.NameNotFoundException|RuntimeException ignored){}
        return "?";
    }
    private static String check(String nonce){
        Process p=null;
        try{
            p=new ProcessBuilder("logcat","-b","main","-d","-v","raw","-s","Kiwi407Proof:I").start();
            if(!p.waitFor(2600,TimeUnit.MILLISECONDS)||p.exitValue()!=0)return "?";
            try(BufferedReader r=new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8))){
                for(String line;(line=r.readLine())!=null;)if(line.trim().equals(nonce))return "1";
            }
            return "0";
        }catch(InterruptedException e){Thread.currentThread().interrupt();return "?";}
        catch(IOException|RuntimeException e){return "?";}
        finally{if(p!=null)p.destroyForcibly();}
    }
    @Override public void onReceive(Context context,Intent intent){
        if(intent==null||!"com.otojeta.peugeot407.CHECK_LOG".equals(intent.getAction())||!isOrderedBroadcast())return;
        String nonce=intent.getStringExtra("nonce");
        if(nonce==null||!nonce.matches("[a-f0-9]{32}"))return;
        PendingResult result=goAsync();
        Context c=context.getApplicationContext();
        new Thread(()->{
            try{
                JournalAccess a=JournalAccess.read(c);
                String proof=a.allowed()?check(nonce):"?";
                recent=!a.allowed()?"ADB · нет права на чтение":"1".equals(proof)?"ADB · метка прочитана":
                    "0".equals(proof)?"ADB · метка не видна":"ADB · тест не завершён";
                tested=SystemClock.elapsedRealtime();
                String report="KIWI178 uid="+android.os.Process.myUid()+" pm="+(a.installed?1:0)+
                    " self="+(a.process?1:0)+" flag="+permissionFlag(c)+" gid="+logGroup()+" proof="+proof;
                result.setResult(-1,report,null);
            }finally{result.finish();}
        },"407-LogCheck").start();
    }
}
