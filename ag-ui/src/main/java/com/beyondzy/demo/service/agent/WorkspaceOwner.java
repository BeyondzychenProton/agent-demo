package com.beyondzy.demo.service.agent;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** 同一本机工作区只允许一个启用协作的进程调度。进程退出由内核释放，禁止删除锁文件抢占。 */
public final class WorkspaceOwner implements AutoCloseable {
    private static final Set<Path> LOCAL = ConcurrentHashMap.newKeySet();
    private final Path path;
    private final FileChannel channel;

    private WorkspaceOwner(Path path, FileChannel channel) {
        this.path = path;
        this.channel = channel;
    }

    public static WorkspaceOwner acquire(Path workspace, int waitSeconds) throws IOException, InterruptedException {
        if (waitSeconds < 0 || waitSeconds > 300) throw new IllegalArgumentException("接管等待秒数应在 0 至 300 之间");
        Path path = Files.createDirectories(workspace).toRealPath().resolve(".specialists.lock");
        // 同 JVM 不为同一文件重复开关通道，避免部分平台上关闭一个通道释放整个进程的锁。
        if (!LOCAL.add(path)) throw occupied();
        FileChannel channel = null;
        boolean acquired = false;
        try {
            channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(waitSeconds);
            while (channel.tryLock() == null) {
                if (System.nanoTime() >= deadline) throw occupied();
                Thread.sleep(100);
            }
            acquired = true;
            return new WorkspaceOwner(path, channel);
        } finally {
            if (!acquired) {
                try { if (channel != null) channel.close(); }
                finally { LOCAL.remove(path); }
            }
        }
    }

    private static IllegalStateException occupied() {
        return new IllegalStateException("已有协作进程占用该工作区，等待原进程退出后再接管");
    }

    @Override public synchronized void close() throws IOException {
        if (!channel.isOpen()) return;
        channel.close();
        LOCAL.remove(path);
    }
}
