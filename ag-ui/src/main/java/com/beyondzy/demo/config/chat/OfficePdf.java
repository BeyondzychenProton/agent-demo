package com.beyondzy.demo.config.chat;

import java.nio.charset.StandardCharsets;

/** 在同一固定镜像内只做结构预检，不挂载目录、不提取正文。解析进程和管道均有上限。 */
public final class OfficePdf {
    private OfficePdf() {}

    private static final String CHECK = """
            from pypdf import PdfReader
            import io,sys
            doc=PdfReader(io.BytesIO(sys.stdin.buffer.read()),strict=True)
            if doc.is_encrypted: sys.exit(3)
            if not 0<len(doc.pages)<=1000: sys.exit(4)
            for page in doc.pages:
                if page.get('/Type')!='/Page': sys.exit(4)
                if '/Contents' in page: page['/Contents'].get_object()
            """;

    public static void check(String image, byte[] data) {
        if (data.length < 12 || !new String(data, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-")
                || !new String(data, Math.max(0, data.length - 1024), Math.min(1024, data.length),
                        StandardCharsets.ISO_8859_1).stripTrailing().endsWith("%%EOF"))
            throw new IllegalArgumentException("INVALID_PDF");
        if (!image.matches("[a-z0-9][a-z0-9./:_-]*@sha256:[a-f0-9]{64}"))
            throw new IllegalStateException("PDF_CHECK_UNAVAILABLE");
        var result = OfficeDocker.run(data, 25, 1024, "run", "--rm", "-i", "--pull=never",
                "--network=none", "--read-only", "--user=10001:10001", "--cap-drop=ALL",
                "--security-opt=no-new-privileges", "--pids-limit=32", "--cpus=1", "--memory=512m",
                "--memory-swap=512m", image, "timeout", "-k", "1", "15", "python3", "-I", "-c", CHECK);
        if (result.exit() == 3) throw new IllegalArgumentException("ENCRYPTED_PDF");
        if (result.exit() != 0) throw new IllegalArgumentException("INVALID_PDF");
    }
}
