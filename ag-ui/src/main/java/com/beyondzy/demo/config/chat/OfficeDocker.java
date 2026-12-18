package com.beyondzy.demo.config.chat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

/** 仅调用本机 Docker CLI。两条管道同时排水，任一越限立即停止，不把命令或输出写到异常中。 */
final class OfficeDocker {
    record Result(int exit, byte[] data, String error) {
        String text() { return new String(data, StandardCharsets.UTF_8); }
        byte[] checked() {
            if (exit != 0) throw new IllegalStateException("隔离容器操作失败，退出码 " + exit);
            return data;
        }
    }

    static String checked(String... args) {
        return new String(run(20, 256 * 1024, args).checked(), StandardCharsets.UTF_8).strip();
    }

    static Result run(int seconds, int limit, String... args) {
        return run(new byte[0], seconds, limit, args);
    }

    static Result run(byte[] stdin, int seconds, int limit, String... args) {
        List<String> command = new ArrayList<>();
        command.add("docker");
        command.addAll(List.of(args));
        try {
            var process = new ProcessBuilder(command).start();
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                try {
                    var input = pool.submit(() -> {
                        try (var stream = process.getOutputStream()) { stream.write(stdin); }
                        return null;
                    });
                    var out = pool.submit(() -> read(process.getInputStream(), limit, process));
                    var err = pool.submit(() -> read(process.getErrorStream(), 64 * 1024, process));
                    if (!process.waitFor(seconds, TimeUnit.SECONDS)) throw new TimeoutException();
                    input.get(2, TimeUnit.SECONDS);
                    return new Result(process.exitValue(), out.get(2, TimeUnit.SECONDS),
                            new String(err.get(2, TimeUnit.SECONDS), StandardCharsets.UTF_8));
                } finally {
                    if (process.isAlive()) process.destroyForcibly();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("容器调用已中断");
        } catch (IOException | ExecutionException | TimeoutException e) {
            throw new IllegalStateException("容器不可用、传输超限或超时");
        }
    }

    private static byte[] read(InputStream stream, int limit, Process process) throws IOException {
        try (stream) {
            byte[] bytes = stream.readNBytes(limit + 1);
            if (bytes.length > limit) {
                process.destroyForcibly();
                throw new IOException("传输超限");
            }
            return bytes;
        }
    }
}
