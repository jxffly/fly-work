package com.example.aeron.spring.autoconfigure.client;

import com.example.aeron.spring.autoconfigure.client.TradingClient.Reply;
import com.example.aeron.spring.protocol.codec.CommandEncoder;
import io.aeron.Publication;
import org.agrona.DirectBuffer;
import java.util.LinkedHashMap;
import java.util.concurrent.*;

/** 多线程仅调用 submit。取号、编码、重试和回执匹配由 trading-ingress 线程独占。 */
final class ClientIngress {
    @FunctionalInterface
    interface Command {
        int encode(CommandEncoder encoder, long correlationId);
    }

    @FunctionalInterface
    interface Offer {
        long send(DirectBuffer buffer, int offset, int length);
    }

    private record Call(Command command, long deadline, CompletableFuture<Reply> future) {}

    private final ArrayBlockingQueue<Call> queue;
    private final LinkedHashMap<Long, Call> pending = new LinkedHashMap<>();
    private final CommandEncoder encoder = new CommandEncoder();
    private final int maxInFlight;
    private long nextDeadline = Long.MAX_VALUE;
    private long correlationId;
    private Call retry;
    private int length;

    ClientIngress(int capacity, int maxInFlight) {
        queue = new ArrayBlockingQueue<>(capacity);
        this.maxInFlight = maxInFlight;
    }

    CompletableFuture<Reply> submit(Command command, long deadline) {
        var future = new CompletableFuture<Reply>();
        if (!queue.offer(new Call(command, deadline, future)))
            throw new RejectedExecutionException("Queue full");
        return future;
    }

    int inFlight() { return pending.size(); }

    // 多个 HTTP 线程取时间和入队的顺序可能不同。只在最早期限到达时扫描有界的在途集合。
    int expire(long now) {
        if (now < nextDeadline) return 0;
        nextDeadline = Long.MAX_VALUE;
        int expired = 0;
        var calls = pending.values().iterator();
        while (calls.hasNext()) {
            var call = calls.next();
            if (call.deadline() > now) {
                nextDeadline = Math.min(nextDeadline, call.deadline());
                continue;
            }
            calls.remove();
            // 调用方的 orTimeout 也可能先完成，仍需释放额度。迟到的回执将找不到对应编号。
            if (!call.future().isDone()) {
                call.future().completeExceptionally(new TimeoutException("Receipt timeout, outcome unknown"));
            }
            expired++;
        }
        return expired;
    }

    // 只有达到 Publication 的位置上限才主动结束会话。
    int drain(Offer offer) {
        int work = 0;
        for (int i = 0; i < 32 && pending.size() < maxInFlight; i++) {
            if (retry == null) {
                retry = queue.poll();
                if (retry == null) break;
                length = 0;
            }
            if (retry.future().isDone() || System.nanoTime() >= retry.deadline()) {
                retry.future().completeExceptionally(new TimeoutException());
                retry = null;
                continue;
            }
            // 背压时保留当前帧和编号，成功后才能覆盖缓冲区。
            if (length == 0) length = retry.command().encode(encoder, ++correlationId);
            long sent = offer.send(encoder.buffer(), 0, length);
            if (sent == Publication.MAX_POSITION_EXCEEDED) return -1;
            // CLOSED、NOT_CONNECTED 可能处于 Leader 切换中。和背压、管理操作一样，
            // 先回到 pollEgress 推进会话状态，保留尚未发送的原帧。
            if (sent < 0) break;
            // offer 成功仅表示传输层已接收这帧，业务结果要等集群回执。
            pending.put(correlationId, retry);
            nextDeadline = Math.min(nextDeadline, retry.deadline());
            retry = null;
            work++;
        }
        return work;
    }

    CompletableFuture<Reply> remove(long id) {
        var call = pending.remove(id);
        return call == null ? null : call.future();
    }

    void disconnect() {
        var error = new IllegalStateException("Session closed, outcome unknown");
        pending.values().forEach(c -> c.future().completeExceptionally(error));
        pending.clear();
        nextDeadline = Long.MAX_VALUE;
        if (retry != null) retry.future().completeExceptionally(error);
        retry = null;
        Call c;
        while ((c = queue.poll()) != null) c.future().completeExceptionally(error);
    }
}
