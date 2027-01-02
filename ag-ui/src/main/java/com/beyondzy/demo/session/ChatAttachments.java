package com.beyondzy.demo.session;

import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.time.Clock;
import java.util.*;

/** 隔离版本只支持单个 UTF-8 文本。原文不进输入快照，只在所属轮推理前读取。 */
public final class ChatAttachments {
    private final InputQueue queue;
    private final Clock clock;
    ChatAttachments(InputQueue queue,Clock clock) {
        this.queue=queue;
        this.clock=clock;
        queue.db.queryForList("SELECT attachment_id,text_body,expires_at,request_id FROM chat_attachment WHERE 1=0");
    }
    public record Upload(String name,String data) {}
    public record File(String id,String name,int size,String type,long expiresAt) {}

    public File upload(String thread,Upload upload) {
        queue.requireAdmission();
        if (upload.name()==null || !upload.name().matches("[一-龥a-zA-Z0-9 _.-]{1,110}[.][tT][xX][tT]")
                || upload.data()==null || upload.data().length()>90000) throw new IllegalArgumentException("请上传 64 KiB 以内的纯文本文件");
        byte[] bytes=Base64.getDecoder().decode(upload.data());
        if (bytes.length==0 || bytes.length>65536) throw new IllegalArgumentException("附件大小不符");
        String text;
        try { text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(); }
        catch (CharacterCodingException e) { throw new IllegalArgumentException("文件需要 UTF-8 编码"); }
        if (text.isBlank() || text.codePoints().anyMatch(c->Character.isISOControl(c) && c!=9 && c!=10 && c!=13))
            throw new IllegalArgumentException("文件包含无效内容");
        return queue.tx.execute(tx->{
            var s=queue.scope(thread,true);
            if (s.hidden() || queue.db.queryForObject("SELECT COUNT(*) FROM chat_attachment WHERE session_pk=? AND request_id IS NULL",
                    Integer.class,s.pk())>=5) throw new IllegalStateException("当前对话不能继续上传");
            File file=new File(UUID.randomUUID().toString(),upload.name(),bytes.length,"text/plain",clock.millis()+86400000);
            queue.db.update("INSERT INTO chat_attachment(session_pk,attachment_id,file_name,byte_size,text_body,expires_at) VALUES(?,?,?,?,?,?)",
                    s.pk(),file.id,file.name,file.size,text,file.expiresAt);
            return file;
        });
    }
    public boolean cancel(String thread,String id) {
        var s=queue.scope(thread,false);
        return s!=null && queue.db.update("DELETE FROM chat_attachment WHERE session_pk=? AND attachment_id=? AND request_id IS NULL",s.pk(),id)==1;
    }
    void bind(InputQueue.Scope s,String request,List<String> ids,Map<String,Object> metadata) {
        if (ids.size()!=1 || queue.db.update("UPDATE chat_attachment SET request_id=? WHERE session_pk=? AND attachment_id=? "+
                "AND request_id IS NULL AND expires_at>?",request,s.pk(),ids.getFirst(),clock.millis())!=1)
            throw new IllegalArgumentException("附件不可用，请重新上传");
        metadata.put("chat_attachment_id",ids.getFirst());
    }
    String read(InputQueue.Scope s,String request,String id) {
        if (s==null || s.hidden()) throw new IllegalStateException("无法读取附件");
        var rows=queue.db.queryForList("SELECT text_body FROM chat_attachment WHERE session_pk=? AND request_id=? AND attachment_id=? AND expires_at>?",
                String.class,s.pk(),request,id,clock.millis());
        if (rows.size()!=1) throw new IllegalArgumentException("附件不可用，请重新上传");
        return rows.getFirst();
    }
    void clean() {
        queue.db.update("DELETE FROM chat_attachment WHERE expires_at<=?",clock.millis());
    }
}
