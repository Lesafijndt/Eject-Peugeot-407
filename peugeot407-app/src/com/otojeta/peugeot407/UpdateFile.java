package com.otojeta.peugeot407;

import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.database.*;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;
import java.net.*;
import javax.net.ssl.HttpsURLConnection;
import java.util.Arrays;

public final class UpdateFile extends ContentProvider {
    private static final String MIME="application/vnd.android.package-archive";
    private static final Uri URI_APK=Uri.parse("content://com.otojeta.peugeot407.update/companion.apk");
    private static File file(Context c){return new File(c.getCacheDir(),"verified.apk");}
    public boolean onCreate(){return true;}
    public String getType(Uri uri){return MIME;}
    public Cursor query(Uri uri,String[] projection,String selection,String[] args,String order){
        if(!URI_APK.equals(uri))return null;
        MatrixCursor m=new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE});
        m.addRow(new Object[]{"Peugeot407.apk",file(getContext()).length()});return m;
    }
    public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        if(!URI_APK.equals(uri)||!"r".equals(mode))throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file(getContext()),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
    public int delete(Uri uri,String sel,String[] args){throw new UnsupportedOperationException();}
    public int update(Uri uri,ContentValues v,String sel,String[] args){throw new UnsupportedOperationException();}
    private static File newDownload(File cache) throws IOException {
        File[] stale=cache.listFiles((dir,name)->name.matches("eject_update_[0-9]+\\.apk|p407[0-9]+\\.apk"));
        if(stale!=null)for(File file:stale)if(file.isFile())file.delete();
        long stamp=System.currentTimeMillis();
        File tmp=new File(cache,"eject_update_"+stamp+".apk");
        if(!tmp.createNewFile())throw new IOException("Не удалось создать временный APK");
        return tmp;
    }
    private static Signature[] signers(PackageInfo info){
        if(Build.VERSION.SDK_INT>=28)
            return info.signingInfo==null?null:info.signingInfo.getApkContentsSigners();
        return info.signatures;
    }
    static synchronized String download(Context c,String url)throws Exception{
        URL source=new URL(url);
        if(!"https".equals(source.getProtocol())||source.getUserInfo()!=null)throw new IOException("Нужна HTTPS-ссылка");
        HttpsURLConnection conn=(HttpsURLConnection)source.openConnection();
        conn.setConnectTimeout(12000);conn.setReadTimeout(15000);conn.setInstanceFollowRedirects(false);
        File tmp=newDownload(c.getCacheDir());
        try{
            if(conn.getResponseCode()!=200)throw new IOException("Нужна прямая ссылка на APK без перенаправления");
            try(InputStream in=conn.getInputStream();FileOutputStream out=new FileOutputStream(tmp)){
                byte[] buffer=new byte[16384];int n,total=0;
                while((n=in.read(buffer))!=-1){
                    total+=n;if(total>16*1024*1024)throw new IOException("Файл больше 16 МБ");out.write(buffer,0,n);
                }
            }
            PackageManager pm=c.getPackageManager();
            int flags=Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
            PackageInfo local=pm.getPackageInfo(c.getPackageName(),flags);
            PackageInfo next=pm.getPackageArchiveInfo(tmp.getPath(),flags);
            Signature[] installed=signers(local);
            if(next==null || !local.packageName.equals(next.packageName)||installed==null||installed.length==0||
                !Arrays.equals(installed,signers(next)))throw new IOException("Имя пакета или подпись не совпадает");
            if(Build.VERSION.SDK_INT>=28?next.getLongVersionCode()<=local.getLongVersionCode():next.versionCode<=local.versionCode)throw new IOException("Версия не новее установленной");
            if(!tmp.renameTo(file(c)))throw new IOException("Не удалось сохранить APK");
            return next.versionName;
        }finally{conn.disconnect();tmp.delete();}
    }
    static void check(android.app.Activity a){
        SharedPreferences p=CarExtras.prefs(a);
        String url=p.getString("updateUrl","");
        long now=System.currentTimeMillis(),last=p.getLong("lastCheck",0);
        if(url.isEmpty()||now>=last&&now-last<86400000)return;
        p.edit().putLong("lastCheck",now).apply();
        new Thread(()->{
            try{
                String v=download(a,url);
                if(!url.equals(p.getString("updateUrl","")))return;
                p.edit().putString("checkResult","Доступна версия "+v).apply();
                a.runOnUiThread(()->{
                    if(a.isDestroyed()||a.isFinishing()||!a.hasWindowFocus())return;
                    new android.app.AlertDialog.Builder(a).setTitle("Установить "+v+"?")
                        .setMessage("Подпись совпадает. Android запросит подтверждение.")
                        .setNegativeButton("Позже",null).setPositiveButton("Открыть", (d,w)->{
                            try{install(a);}catch(Exception e){android.widget.Toast.makeText(a,"Установщик недоступен",1).show();}
                        }).show();
                });
            }catch(Exception ex){p.edit().putString("checkResult","Версия не новее установленной".equals(ex.getMessage())?"Новой версии нет":"Не удалось проверить обновление").apply();}
        },"Check407").start();
    }
    static void install(Context c){
        c.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(URI_APK,MIME).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }
}

