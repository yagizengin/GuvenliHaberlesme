package com.ktu.haberlesme.server;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.ktu.haberlesme.protocol.DeliveryPayload;
import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.MessageType;
import com.ktu.haberlesme.util.Logger;

final class DeliveryTracker {
    private record Original(ClientHandler sender, DeliveryPayload payload){}

    private record Pending(Original original, ClientHandler recipient, UUID id, long deadline, Thread timer){}

    private final Map<UUID, Pending> pending = new HashMap<>();
    private final Set<Original> originals = new HashSet<>();
    private final long timeoutMillis;

    DeliveryTracker(long timeoutMillis){
        this.timeoutMillis = timeoutMillis;
    }

    synchronized boolean contains(ClientHandler sender, DeliveryPayload payload){
        return originals.contains(new Original(sender, payload));
    }

    // Her gondericinin tek okuma dongusu var. Ayni kimligi teslim beklerken tekrar kullanamaz.
    void sendLast(ClientHandler sender, ClientHandler recipient, DeliveryPayload original,
                  UUID id, Frame frame) throws IOException{
        // Son cerceve yazilirken gelen ACK, kayit eklenene kadar bekler.
        synchronized(recipient){
            recipient.send(frame);
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
            synchronized(this){
                if(sender.isClosed() || recipient.isClosed()) throw new IOException("Connection closed");
                var source = new Original(sender, original);
                Thread timer = Thread.ofVirtual().unstarted(() -> expire(id, deadline));
                pending.put(id, new Pending(source, recipient, id, deadline, timer));
                originals.add(source);
                timer.start();
            }
        }
    }

    private synchronized boolean remove(Pending item){
        if(!pending.remove(item.id(), item)) return false;
        originals.remove(item.original());
        if(Thread.currentThread() != item.timer()) item.timer().interrupt();
        return true;
    }

    void confirm(ClientHandler recipient, DeliveryPayload ack){
        Pending item;
        synchronized(recipient){
            synchronized(this){
                item = pending.get(ack.id());
                if(item == null || item.recipient() != recipient || item.original().payload().kind() != ack.kind())
                    return;
                remove(item);
            }
        }
        // Gonderene yazarken alicinin kilidini tutma
        reply(item, System.nanoTime() - item.deadline() >= 0 ? "DELIVERY_TIMEOUT" : null);
    }

    private void expire(UUID id, long deadline){
        try{
            TimeUnit.NANOSECONDS.sleep(deadline - System.nanoTime());
        } catch(InterruptedException e){
            return;
        }
        Pending item;
        synchronized(this){
            item = pending.get(id);
            if(item == null || item.timer() != Thread.currentThread() || !remove(item)) return;
        }
        reply(item, "DELIVERY_TIMEOUT");
    }

    void disconnect(ClientHandler client){
        List<Pending> lost;
        synchronized(this){
            lost = pending.values().stream()
                .filter(p -> p.recipient() == client || p.original().sender() == client).toList();
            for(Pending item : lost) remove(item);
        }
        for(Pending item : lost){
            if(item.recipient() == client) reply(item, "DELIVERY_UNAVAILABLE");
        }
    }

    private void reply(Pending item, String error){
        ClientHandler sender = item.original().sender();
        DeliveryPayload original = item.original().payload();
        try{
            if(error == null){
                sender.send(new Frame(MessageType.DELIVERED, original.encode()));
                Logger.info("Delivered " + original.kind() + " " + original.id());
            } else {
                sender.sendDeliveryError(error, original);
            }
        } catch(IOException e){
            Logger.error("Could not report delivery " + original.id(), e);
        }
    }
}
