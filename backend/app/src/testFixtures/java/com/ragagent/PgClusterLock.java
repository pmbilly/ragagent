package com.ragagent;

import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Path;

/**
 * 真 PG 集成测试的跨 JVM 串行锁。
 *
 * <p>Surefire {@code forkCount=2} 会并行跑测试类，而 RLS 两个用例都会执行 V12
 * （{@code ALTER ROLE ...}）并创建/删除库——并发时 PostgreSQL 报
 * {@code tuple concurrently updated}。用仓库内固定锁文件把这两类用例串起来。</p>
 */
public final class PgClusterLock implements AutoCloseable {

    private static final Path LOCK_FILE = Path.of("target", "pg-cluster-it.lock");

    private final RandomAccessFile file;
    private final FileChannel channel;
    private final FileLock lock;

    private PgClusterLock(RandomAccessFile file, FileChannel channel, FileLock lock) {
        this.file = file;
        this.channel = channel;
        this.lock = lock;
    }

    public static PgClusterLock acquire() {
        try {
            Path path = LOCK_FILE.toAbsolutePath();
            path.getParent().toFile().mkdirs();
            RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw");
            FileChannel channel = file.getChannel();
            return new PgClusterLock(file, channel, channel.lock());
        } catch (Exception e) {
            throw new IllegalStateException("无法获取 PG 集成测试锁", e);
        }
    }

    @Override
    public void close() {
        try {
            lock.release();
        } catch (Exception ignored) {
            // 释放失败不掩盖测试结果
        }
        try {
            channel.close();
            file.close();
        } catch (Exception ignored) {
            // 同上
        }
    }
}
