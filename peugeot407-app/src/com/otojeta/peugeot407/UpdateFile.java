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
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class UpdateFile extends ContentProvider {
    private static final String MIME="application/vnd.android.package-archive";
    private static final String URI_APK_TEXT="content://com.otojeta.peugeot407.update/companion.apk";
    private static Uri apkUri(){return Uri.parse(URI_APK_TEXT);}
    static final String GITHUB_LATEST_API="https://api.github.com/repos/Lesafijndt/Eject-Peugeot-407/releases/latest";
    private static final String[] ALLOWED_GH_HOSTS={
        "github.com",
        "api.github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com"
    };

    static final class ReleaseInfo {
        final String tag, version, apkUrl, notes;
        ReleaseInfo(String tag, String version, String apkUrl, String notes) {
            this.tag = tag;
            this.version = version;
            this.apkUrl = apkUrl;
            this.notes = notes;
        }
    }

    private static File file(Context c){return new File(c.getCacheDir(),"verified.apk");}
    public boolean onCreate(){return true;}
    public String getType(Uri uri){return MIME;}
    public Cursor query(Uri uri,String[] projection,String selection,String[] args,String order){
        if(!apkUri().equals(uri))return null;
        MatrixCursor m=new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE});
        m.addRow(new Object[]{"Peugeot407.apk",file(getContext()).length()});return m;
    }
    public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        if(!apkUri().equals(uri)||!"r".equals(mode))throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file(getContext()),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
    public int delete(Uri uri,String sel,String[] args){throw new UnsupportedOperationException();}
    public int update(Uri uri,ContentValues v,String sel,String[] args){throw new UnsupportedOperationException();}

    static boolean isAllowedGitHubHost(String host){
        if(host==null||host.isEmpty())return false;
        String h=host.toLowerCase(java.util.Locale.ROOT);
        for(String allowed:ALLOWED_GH_HOSTS)if(allowed.equals(h))return true;
        return false;
    }

    private static int[] parseVersionParts(String raw){
        if(raw==null)return null;
        String s=raw.trim();
        if(s.startsWith("v")||s.startsWith("V"))s=s.substring(1).trim();
        int dash=s.indexOf('-');
        if(dash>=0)s=s.substring(0,dash).trim();
        if(s.isEmpty())return null;
        String[] seg=s.split("\\.");
        if(seg.length==0||seg.length>4)return null;
        int[] out=new int[4];
        for(int i=0;i<seg.length;i++){
            if(seg[i].isEmpty()||seg[i].length()>6)return null;
            for(int j=0;j<seg[i].length();j++){
                char ch=seg[i].charAt(j);
                if(ch<'0'||ch>'9')return null;
            }
            out[i]=Integer.parseInt(seg[i]);
        }
        return out;
    }

    static boolean isNewerVersion(String remote, String local){
        int[] r=parseVersionParts(remote);
        int[] l=parseVersionParts(local);
        if(r==null||l==null)return false;
        for(int i=0;i<4;i++){
            if(r[i]!=l[i])return r[i]>l[i];
        }
        return false;
    }

    private static String jsonString(String src, String key){
        if(src==null)return null;
        String needle="\""+key+"\"";
        int idx=src.indexOf(needle);
        while(idx>=0){
            int p=idx+needle.length();
            while(p<src.length()&&Character.isWhitespace(src.charAt(p)))p++;
            if(p<src.length()&&src.charAt(p)==':'){
                p++;
                while(p<src.length()&&Character.isWhitespace(src.charAt(p)))p++;
                if(p<src.length()&&src.charAt(p)=='"'){
                    StringBuilder sb=new StringBuilder();
                    p++;
                    while(p<src.length()){
                        char ch=src.charAt(p++);
                        if(ch=='"')return sb.toString();
                        if(ch=='\\'&&p<src.length()){
                            char esc=src.charAt(p++);
                            if(esc=='n')sb.append('\n');
                            else if(esc=='r')sb.append('\r');
                            else if(esc=='t')sb.append('\t');
                            else if(esc=='u'&&p+4<=src.length()){
                                sb.append((char)Integer.parseInt(src.substring(p,p+4),16));
                                p+=4;
                            }else sb.append(esc);
                        }else sb.append(ch);
                    }
                    return null;
                }
                return null;
            }
            idx=src.indexOf(needle,idx+needle.length());
        }
        return null;
    }

    static ReleaseInfo parseGitHubRelease(String json){
        if(json==null||json.isEmpty())return null;
        try{
            String tag=jsonString(json,"tag_name");
            if(tag==null||tag.trim().isEmpty())return null;
            tag=tag.trim();
            String version=tag.replaceFirst("^[vV]","").trim();
            if(parseVersionParts(version)==null)return null;
            String notes=jsonString(json,"body");
            if(notes==null)notes="";
            int assetsKey=json.indexOf("\"assets\"");
            if(assetsKey<0)return null;
            int arrStart=json.indexOf('[',assetsKey);
            if(arrStart<0)return null;
            int depth=0,objStart=-1;
            boolean inStr=false,esc=false;
            for(int i=arrStart+1;i<json.length();i++){
                char ch=json.charAt(i);
                if(inStr){
                    if(esc)esc=false;
                    else if(ch=='\\')esc=true;
                    else if(ch=='"')inStr=false;
                    continue;
                }
                if(ch=='"'){inStr=true;continue;}
                if(ch=='{'){
                    if(depth==0)objStart=i;
                    depth++;
                }else if(ch=='}'){
                    depth--;
                    if(depth==0&&objStart>=0){
                        String chunk=json.substring(objStart,i+1);
                        String name=jsonString(chunk,"name");
                        String url=jsonString(chunk,"browser_download_url");
                        if(name!=null&&url!=null&&name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")){
                            url=url.trim();
                            if(url.startsWith("https://")){
                                URL parsed=new URL(url);
                                if(parsed.getUserInfo()==null&&isAllowedGitHubHost(parsed.getHost())){
                                    return new ReleaseInfo(tag,version,url,notes);
                                }
                            }
                        }
                        objStart=-1;
                    }
                }else if(ch==']'&&depth==0){
                    break;
                }
            }
            return null;
        }catch(Exception ignored){
            return null;
        }
    }

    static ReleaseInfo fetchLatestGitHubRelease() throws IOException {
        URL source=new URL(GITHUB_LATEST_API);
        HttpsURLConnection conn=(HttpsURLConnection)source.openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(12000);
        conn.setInstanceFollowRedirects(false);
        conn.setRequestProperty("User-Agent","Eject-Peugeot-407");
        conn.setRequestProperty("Accept","application/vnd.github+json");
        try{
            int code=conn.getResponseCode();
            if(code!=200)throw new IOException("GitHub вернул код "+code);
            ByteArrayOutputStream bos=new ByteArrayOutputStream();
            try(InputStream in=conn.getInputStream()){
                byte[] buf=new byte[8192];int n,total=0;
                while((n=in.read(buf))!=-1){
                    total+=n;if(total>256*1024)throw new IOException("Ответ GitHub слишком велик");
                    bos.write(buf,0,n);
                }
            }
            ReleaseInfo info=parseGitHubRelease(new String(bos.toByteArray(),StandardCharsets.UTF_8));
            if(info==null)throw new IOException("В релизе GitHub не найден APK");
            return info;
        }finally{conn.disconnect();}
    }

    static String installedVersionName(Context c){
        try{
            PackageInfo info=c.getPackageManager().getPackageInfo(c.getPackageName(),0);
            return info.versionName==null?"":info.versionName;
        }catch(Exception ignored){return "";}
    }

    static String availableVersion(Context c){
        String v=CarExtras.prefs(c).getString("ghAvailVersion","");
        return (!v.isEmpty()&&isNewerVersion(v,installedVersionName(c)))?v:"";
    }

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

    private static String verifyAndPromoteApk(Context c, File tmp) throws Exception {
        PackageManager pm=c.getPackageManager();
        int flags=Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
        PackageInfo local=pm.getPackageInfo(c.getPackageName(),flags);
        PackageInfo next=pm.getPackageArchiveInfo(tmp.getPath(),flags);
        Signature[] installed=signers(local);
        if(next==null || !local.packageName.equals(next.packageName)||installed==null||installed.length==0||
            !Arrays.equals(installed,signers(next)))throw new IOException("Имя пакета или подпись не совпадает");
        if(Build.VERSION.SDK_INT>=28?next.getLongVersionCode()<=local.getLongVersionCode():next.versionCode<=local.versionCode)
            throw new IOException("Версия не новее установленной");
        if(!tmp.renameTo(file(c)))throw new IOException("Не удалось сохранить APK");
        return next.versionName;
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
            return verifyAndPromoteApk(c,tmp);
        }finally{conn.disconnect();tmp.delete();}
    }

    static synchronized String downloadGitHub(Context c,String url)throws Exception{
        String current=url;
        File tmp=newDownload(c.getCacheDir());
        try{
            for(int hop=0;hop<4;hop++){
                URL source=new URL(current);
                if(!"https".equals(source.getProtocol())||source.getUserInfo()!=null||!isAllowedGitHubHost(source.getHost())){
                    throw new IOException("Недопустимый адрес GitHub");
                }
                HttpsURLConnection conn=(HttpsURLConnection)source.openConnection();
                conn.setConnectTimeout(12000);
                conn.setReadTimeout(20000);
                conn.setInstanceFollowRedirects(false);
                conn.setRequestProperty("User-Agent","Eject-Peugeot-407");
                try{
                    int code=conn.getResponseCode();
                    if(code==301||code==302||code==303||code==307||code==308){
                        String loc=conn.getHeaderField("Location");
                        if(loc==null||loc.isEmpty())throw new IOException("Пустой редирект GitHub");
                        current=new URL(source,loc).toString();
                        continue;
                    }
                    if(code!=200)throw new IOException("GitHub вернул код "+code);
                    try(InputStream in=conn.getInputStream();FileOutputStream out=new FileOutputStream(tmp)){
                        byte[] buffer=new byte[16384];int n,total=0;
                        while((n=in.read(buffer))!=-1){
                            total+=n;if(total>16*1024*1024)throw new IOException("Файл больше 16 МБ");out.write(buffer,0,n);
                        }
                    }
                    return verifyAndPromoteApk(c,tmp);
                }finally{conn.disconnect();}
            }
            throw new IOException("Слишком много редиректов GitHub");
        }finally{tmp.delete();}
    }

    static void checkGitHubQuiet(android.app.Activity a){
        SharedPreferences p=CarExtras.prefs(a);
        long now=System.currentTimeMillis(),last=p.getLong("lastGhCheck",0);
        if(now>=last&&now-last<86400000L)return;
        p.edit().putLong("lastGhCheck",now).apply();
        Context app=a.getApplicationContext();
        new Thread(()->{
            try{
                ReleaseInfo info=fetchLatestGitHubRelease();
                String cur=installedVersionName(app);
                if(isNewerVersion(info.version,cur)){
                    p.edit().putString("ghAvailVersion",info.version)
                        .putString("ghAvailUrl",info.apkUrl)
                        .putString("ghCheckResult","Доступна v"+info.version).apply();
                    AppState.getInstance().notifyListeners();
                }else{
                    p.edit().remove("ghAvailVersion").remove("ghAvailUrl")
                        .putString("ghCheckResult","Актуальная ("+cur+")").apply();
                }
            }catch(Exception ignored){
                // Quiet check: never spam the user on offline head units.
            }
        },"GhCheck407").start();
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
        c.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(apkUri(),MIME).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }
}
