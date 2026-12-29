package com.beyondzy.demo.service.auth.impl;

import com.beyondzy.demo.domain.auth.LoginCaptchaBean;
import com.beyondzy.demo.handler.admin.TokenHasher;
import com.beyondzy.demo.mapper.auth.LoginCaptchaMapper;
import com.beyondzy.demo.mapper.auth.LoginAttemptMapper;
import com.beyondzy.demo.service.auth.LoginCaptchaService;
import com.beyondzy.demo.support.DbTimes;
import java.awt.Color;
import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import javax.imageio.ImageIO;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** 生成 PNG 验证码，答案不出服务端；删除成功的唯一请求才能继续校验。 */
@Service
public class LoginCaptchaServiceImpl implements LoginCaptchaService {
    private static final int TTL_SECONDS = 120;
    private static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private final SecureRandom random = new SecureRandom();
    private final LoginCaptchaMapper mapper;

    private final LoginAttemptMapper attempts;

    public LoginCaptchaServiceImpl(LoginCaptchaMapper mapper, LoginAttemptMapper attempts) {
        this.mapper = mapper;
        this.attempts = attempts;
    }

    @Override
    public Challenge issue(String previousId) {
        if (validId(previousId)) mapper.deleteById(previousId);
        mapper.deleteExpired(DbTimes.now());
        attempts.deleteExpired(DbTimes.now());
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        String id = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 5; i++) code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        String image = render(code.toString());
        LoginCaptchaBean row = new LoginCaptchaBean();
        row.setId(id);
        row.setAnswerHash(TokenHasher.sha256(id + ":" + code));
        row.setExpiresAt(DbTimes.now().plusSeconds(TTL_SECONDS));
        mapper.insert(row);
        return new Challenge(id, image, TTL_SECONDS);
    }

    @Override
    public void verifyAndConsume(String id, String code) {
        if (!validId(id)) throw invalid();
        LoginCaptchaBean row = mapper.selectById(id);
        // 错误输入也消费验证码，不能在同一题上穷举；并发请求只有一次删除成功。
        if (row == null || mapper.deleteById(id) != 1) throw invalid();
        if (!row.getExpiresAt().isAfter(DbTimes.now()) || code == null || code.length() > 16) throw invalid();
        String hash = TokenHasher.sha256(id + ":" + code.strip().toUpperCase(Locale.ROOT));
        if (!MessageDigest.isEqual(hash.getBytes(StandardCharsets.US_ASCII),
                row.getAnswerHash().getBytes(StandardCharsets.US_ASCII))) throw invalid();
    }

    private static boolean validId(String id) { return id != null && id.matches("[A-Za-z0-9_-]{32}"); }
    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "验证码错误或已过期，请刷新后重试");
    }

    private String render(String code) {
        BufferedImage image = new BufferedImage(160, 48, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            g.setColor(new Color(242, 245, 251)); g.fillRect(0, 0, 160, 48);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            for (int i = 0; i < 9; i++) {
                g.setColor(new Color(170 + random.nextInt(65), 180 + random.nextInt(55), 210 + random.nextInt(40)));
                g.drawLine(random.nextInt(160), random.nextInt(48), random.nextInt(160), random.nextInt(48));
            }
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 28));
            for (int i = 0; i < code.length(); i++) {
                var transform = g.getTransform();
                g.rotate((random.nextDouble() - .5) * .4, 20 + i * 28, 25);
                g.setColor(new Color(45 + random.nextInt(40), 65 + random.nextInt(45), 150 + random.nextInt(60)));
                g.drawString(code.substring(i, i + 1), 10 + i * 29, 32 + random.nextInt(5));
                g.setTransform(transform);
            }
        } finally { g.dispose(); }
        try (var output = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", output);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(output.toByteArray());
        } catch (IOException error) { throw new IllegalStateException("无法生成验证码图片", error); }
    }
}
