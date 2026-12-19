package com.otojeta.peugeot407;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

public final class DriveBackup {
    private static final int MAX=4000000;
    public static void save(OutputStream out,String json,String prefs)throws Exception{
        byte[] data=(prefs+"\n"+json).getBytes(StandardCharsets.UTF_8);
        if(data.length>MAX)throw new IOException("Размер копии");
        DataOutputStream writer=new DataOutputStream(out);
        writer.writeUTF("Peugeot407-v120");writer.writeInt(data.length);
        writer.write(MessageDigest.getInstance("SHA-256").digest(data));writer.write(data);writer.flush();
    }
    public static String[] load(InputStream in)throws Exception{
        DataInputStream reader=new DataInputStream(in);
        if(!"Peugeot407-v120".equals(reader.readUTF()))throw new IOException("Формат копии");
        int size=reader.readInt();
        if(size<=0||size>MAX)throw new IOException("Размер копии");
        byte[] expected=new byte[32], data=new byte[size];
        reader.readFully(expected);reader.readFully(data);
        if(reader.read()!=-1 || !Arrays.equals(expected,MessageDigest.getInstance("SHA-256").digest(data)))throw new IOException("Повреждённая копия");
        String[] pair=new String(data,StandardCharsets.UTF_8).split("\n",2);
        if(pair.length!=2)throw new IOException("Неполная копия");
        if(!new TripEngine().restoreStateJson(pair[1],true))throw new IOException("Несовместимая копия");
        return pair;
    }
}

