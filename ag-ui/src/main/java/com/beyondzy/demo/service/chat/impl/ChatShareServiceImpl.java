package com.beyondzy.demo.service.chat.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.domain.chat.ChatShareBean;
import com.beyondzy.demo.mapper.chat.ChatShareMapper;
import com.beyondzy.demo.service.chat.ChatShareService;
import com.beyondzy.demo.service.session.AgentSessionService;
import com.beyondzy.demo.session.ChatSessions;
import io.agentscope.core.util.JsonUtils;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.HtmlUtils;

/** 一会话一条当前分享；修订号防止并发更新，随机码轮换后旧链接立即失效。 */
@Service
public class ChatShareServiceImpl implements ChatShareService {
    private final ChatSessions sessions;
    private final ChatShareMapper mapper;
    private final AgentSessionService directory;
    private final SecureRandom random = new SecureRandom();
    private final Parser markdown = Parser.builder().build();
    private final HtmlRenderer renderer = HtmlRenderer.builder().escapeHtml(true).sanitizeUrls(true).build();
    public ChatShareServiceImpl(ChatSessions sessions, ChatShareMapper mapper, AgentSessionService directory) {
        this.sessions = sessions; this.mapper = mapper; this.directory = directory;
    }
    private ChatShareBean owned(String thread) {
        sessions.assertAccessible(thread);
        if (sessions.thread(thread) == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在");
        return mapper.selectOne(Wrappers.<ChatShareBean>lambdaQuery().eq(ChatShareBean::getUserId, UserContext.require()).eq(ChatShareBean::getThreadId, thread));
    }
    private static ChatSessions.ShareSnapshot snapshot(ChatShareBean row) {
        return readable(JsonUtils.getJsonCodec().fromJson(row.getSnapshotJson(), ChatSessions.ShareSnapshot.class));
    }
    private static State state(ChatShareBean row) {
        return row == null ? new State("NONE", 0, null, null, null) : new State(row.getStatus(), row.getRevision(),
                "ACTIVE".equals(row.getStatus()) ? "/share/" + row.getShareKey() + ".html" : null,
                row.getGmtModified() == null ? null : row.getGmtModified().toString(), "ACTIVE".equals(row.getStatus()) ? snapshot(row) : null);
    }
    public State current(String thread) { return state(owned(thread)); }
    private static ChatSessions.ShareSnapshot readable(ChatSessions.ShareSnapshot value) {
        return new ChatSessions.ShareSnapshot(value.title(), value.seq(), value.messages().stream().map(message ->
                new ChatSessions.SharedMessage(message.role(), "assistant".equals(message.role())
                        ? OpenUiMarkdown.readable(HtmlArtifactMarkdown.readable(message.text())) : message.text())).toList());
    }
    public ChatSessions.ShareSnapshot preview(String thread) { return readable(sessions.shareSnapshot(thread)); }
    /** 一次点击直接冻结当前内容；结果不明时同一请求复用已经生成的链接。 */
    public Link shareNow(String thread, String requestId) {
        synchronized (sessions) {
            var old = owned(thread);
            if (old != null && requestId != null && requestId.equals(old.getRequestId())) {
                if (!"ACTIVE".equals(old.getStatus())) throw new IllegalStateException("该分享已停止，请重新分享");
                return new Link("/share/" + old.getShareKey() + ".html");
            }
            var value = publish(thread, requestId, old == null ? 0 : old.getRevision(), sessions.log(thread).head().seq());
            return new Link(value.path());
        }
    }
    public State publish(String thread, String requestId, long revision, long sourceSeq) {
        if (requestId == null || !requestId.matches("[A-Za-z0-9_-]{1,80}")) throw new IllegalArgumentException("分享请求编号无效");
        synchronized (sessions) {
            var old = owned(thread);
            if (old != null && requestId.equals(old.getRequestId())) {
                if (!"ACTIVE".equals(old.getStatus()) || snapshot(old).seq() != sourceSeq) throw new IllegalStateException("该分享操作已变化，请重新预览");
                return state(old);
            }
            if ((old == null ? 0 : old.getRevision()) != revision) throw new IllegalStateException("分享状态已变化，请重新打开");
            var content = preview(thread);
            if (content.seq() != sourceSeq) throw new IllegalStateException("对话已更新，请重新预览后生成链接");
            byte[] bytes = new byte[32]; random.nextBytes(bytes);
            String key = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            String json = JsonUtils.getJsonCodec().toJson(content);
            if (old == null) {
                var row = new ChatShareBean(); row.setId(UUID.randomUUID().toString()); row.setUserId(UserContext.require()); row.setThreadId(thread);
                row.setShareKey(key); row.setSnapshotJson(json); row.setStatus("ACTIVE"); row.setRevision(1L); row.setRequestId(requestId);
                try { mapper.insert(row); } catch (DuplicateKeyException conflict) { throw new IllegalStateException("分享状态已变化，请重新打开"); }
            } else {
                int changed = mapper.update(new ChatShareBean(), Wrappers.<ChatShareBean>lambdaUpdate().eq(ChatShareBean::getId, old.getId()).eq(ChatShareBean::getRevision, revision)
                        .set(ChatShareBean::getShareKey, key).set(ChatShareBean::getSnapshotJson, json).set(ChatShareBean::getStatus, "ACTIVE")
                        .set(ChatShareBean::getRequestId, requestId).set(ChatShareBean::getRevision, revision + 1));
                if (changed != 1) throw new IllegalStateException("分享状态已变化，请重新打开");
            }
            return current(thread);
        }
    }
    public State revoke(String thread, long revision) {
        synchronized (sessions) {
            var row = owned(thread);
            if (row == null || "REVOKED".equals(row.getStatus())) return state(row);
            if (row.getRevision() != revision) throw new IllegalStateException("分享状态已变化，请重新打开");
            int changed = mapper.update(new ChatShareBean(), Wrappers.<ChatShareBean>lambdaUpdate().eq(ChatShareBean::getId, row.getId()).eq(ChatShareBean::getRevision, revision)
                    .set(ChatShareBean::getStatus, "REVOKED").set(ChatShareBean::getRevision, revision + 1));
            if (changed != 1) throw new IllegalStateException("分享状态已变化，请重新打开");
            return current(thread);
        }
    }
    /** 无需用户身份，仅凭随机码访问冻结数据；每次访问仍检查撤销和来源会话的隐藏标记。 */
    public String html(String key) {
        if (!key.matches("[A-Za-z0-9_-]{43}")) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var row = mapper.selectOne(Wrappers.<ChatShareBean>lambdaQuery().eq(ChatShareBean::getShareKey, key).eq(ChatShareBean::getStatus, "ACTIVE"));
        if (row == null || directory.sidebar(Long.parseLong(row.getUserId()), "session-chat").hidden().contains(row.getThreadId()))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "分享已停止或不存在");
        var value = snapshot(row);
        StringBuilder body = new StringBuilder();
        for (var message : value.messages()) body.append("<article class=\"").append(message.role()).append("\"><h2>")
                .append("user".equals(message.role()) ? "提问" : "海豚").append("</h2>")
                .append(renderSharedMessage(message.text(), "assistant".equals(message.role()))).append("</article>");
        return "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>" + HtmlUtils.htmlEscape(value.title()) + " · 海豚分享</title><style>body{margin:0;background:#f7f9fc;color:#283347;font:16px/1.8 system-ui,sans-serif}main{max-width:896px;margin:40px auto;padding:0 24px}header{margin-bottom:32px}h1{font-size:26px}h2{font-size:14px;color:#4968f4}small{color:#718098}article{background:white;border:1px solid #e1e7f0;border-radius:12px;padding:18px 24px;margin:16px 0;overflow-wrap:anywhere}article.user{background:#eef2ff}pre{overflow:auto;padding:12px;background:#f2f5fb}img{display:none}a{color:#4968f4}</style></head><body><main><header><small>海豚 · 只读对话快照</small><h1>"
                + HtmlUtils.htmlEscape(value.title()) + "</h1><small>分享时间：" + HtmlUtils.htmlEscape(row.getGmtModified().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")))
                + " · 后续对话不会自动追加</small></header>" + body + "</main></body></html>";
    }

    /** 公开快照保留文字摘要，活动 UI 代码块不进入分享页面。 */
    private String renderSharedMessage(String text, boolean assistant) {
        var document = markdown.parse(assistant ? HtmlArtifactMarkdown.readable(text) : text);
        if (assistant) {
            var blocks = new java.util.ArrayList<org.commonmark.node.FencedCodeBlock>();
            document.accept(new org.commonmark.node.AbstractVisitor() {
                @Override public void visit(org.commonmark.node.FencedCodeBlock block) {
                    if (block.getParent() instanceof org.commonmark.node.Document && "openui-lang".equals(block.getInfo().strip().split("\\s+", 2)[0])) blocks.add(block);
                }
            });
            for (var block : blocks) {
                var notice = new org.commonmark.node.Paragraph();
                notice.appendChild(new org.commonmark.node.Text("交互或可视化内容仅在原会话中查看。"));
                block.insertBefore(notice); block.unlink();
            }
        }
        return renderer.render(document);
    }
}
