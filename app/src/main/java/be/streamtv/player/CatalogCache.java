package be.streamtv.player;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Private, source-specific catalog snapshots, streamed one item at a time. */
final class CatalogCache {
    static final long TTL_MS=12L*60*60*1000;
    private static final long MAX_BYTES=80L*1024*1024;
    private static final int MAX_ITEMS=300000, MAX_LINE=1024*1024;
    private final File directory;
    CatalogCache(File privateFiles){directory=new File(privateFiles,"catalog-v1");}
    static final class Snapshot {
        final MainActivity.CatalogResult result;final long savedAt;
        Snapshot(MainActivity.CatalogResult r,long t){result=r;savedAt=t;}
        boolean fresh(long now){return savedAt>0&&now>=savedAt&&now-savedAt<TTL_MS;}
    }
    private File file(String source,int kind)throws Exception{
        byte[] d=MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8));
        StringBuilder id=new StringBuilder();for(byte b:d)id.append(String.format(Locale.ROOT,"%02x",b&255));
        return new File(directory,id+"-"+kind+".gz");
    }
    private static String extension(MainActivity.Channel c){
        if(!c.kind.equals("Films"))return "ts";
        int last=c.url.lastIndexOf('.');String ext=last<0?"mp4":c.url.substring(last+1);return ext.matches("[a-zA-Z0-9]{1,12}")?ext:"mp4";
    }
    private static String limitedLine(BufferedReader r)throws IOException{
        String line=r.readLine();if(line!=null&&line.length()>MAX_LINE)throw new IOException("Cache line too large");return line;
    }
    Snapshot read(String source,int kind){
        try{
            File f=file(source,kind);if(!f.isFile()||f.length()>MAX_BYTES)return null;
            try(BufferedReader r=new BufferedReader(new InputStreamReader(new GZIPInputStream(new FileInputStream(f)),StandardCharsets.UTF_8),32768)){
                String first=limitedLine(r);if(first==null)return null;JSONObject header=new JSONObject(first);
                if(header.optInt("schema")!=1||header.optInt("kind",-1)!=kind)return null;
                long time=header.optLong("savedAt",0);int count=header.optInt("count",-1);if(count<0||count>MAX_ITEMS||time<=0)return null;
                MainActivity.CatalogResult result=new MainActivity.CatalogResult();JSONArray groups=header.getJSONArray("groups");
                for(int i=0;i<groups.length();i++){JSONArray g=groups.getJSONArray(i);result.groups.put(g.getString(0),g.getString(1));}
                for(int i=0;i<count;i++){
                    if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                    String line=limitedLine(r);if(line==null)return null;JSONObject o=new JSONObject(line);MainActivity.Channel c=MainActivity.Channel.read(o);
                    if(!c.kind.equals(MainActivity.K[kind])||!c.id.matches("[0-9]+"))return null;
                    // Credentials are not stored in catalog entries: reconstruct URLs from the current source.
                    c.url=kind==1?source+"&action=get_series_info&series_id="+c.id:MainActivity.streamUrl(source,kind==0?"live":"movie",c.id,kind==0?"ts":o.optString("extension","mp4"));
                    result.list.add(c);
                }
                if(r.readLine()!=null)return null; // consume gzip footer; incomplete/corrupt snapshots are ignored
                return new Snapshot(result,time);
            }
        }catch(Exception e){return null;}
    }
    boolean write(String source,int kind,MainActivity.CatalogResult result){
        File tmp=null;
        try{
            if(result.list.size()>MAX_ITEMS)return false;
            if(!directory.isDirectory()&&!directory.mkdirs())return false;
            File dest=file(source,kind);tmp=File.createTempFile("catalog-",".part",directory);
            JSONArray groups=new JSONArray();for(Map.Entry<String,String> g:result.groups.entrySet())groups.put(new JSONArray(Arrays.asList(g.getKey(),g.getValue())));
            try(FileOutputStream raw=new FileOutputStream(tmp);GZIPOutputStream gzip=new GZIPOutputStream(raw,32768);BufferedWriter w=new BufferedWriter(new OutputStreamWriter(gzip,StandardCharsets.UTF_8),32768)){
                String header=new JSONObject().put("schema",1).put("kind",kind).put("savedAt",System.currentTimeMillis()).put("count",result.list.size()).put("groups",groups).toString();
                if(header.length()>MAX_LINE)return false;w.write(header);w.newLine();
                int index=0;
                for(MainActivity.Channel c:result.list){
                    if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                    JSONObject item=c.obj();item.remove("url");item.put("extension",extension(c));String line=item.toString();if(line.length()>MAX_LINE)return false;
                    w.write(line);w.newLine();if(++index%2000==0){w.flush();if(tmp.length()>MAX_BYTES)return false;}
                }
                w.flush();gzip.finish();raw.getFD().sync();
            }
            if(tmp.length()>MAX_BYTES)return false;
            // Same-directory rename replaces only a complete snapshot; keep the old one if it fails.
            return tmp.renameTo(dest);
        }catch(Exception e){return false;}finally{if(tmp!=null&&tmp.exists())tmp.delete();}
    }
    void clear(){File[] files=directory.listFiles();if(files!=null)for(File f:files)if(f.isFile())f.delete();}
}
