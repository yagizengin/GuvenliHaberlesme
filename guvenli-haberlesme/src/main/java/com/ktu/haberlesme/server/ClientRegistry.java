package com.ktu.haberlesme.server;

import java.util.HashMap;
import java.util.Map;

public class ClientRegistry {
    private final Map<String, ClientHandler> clients = new HashMap<>();
    private final Map<String, ClientHandler> waiting = new HashMap<>();
    final DeliveryTracker deliveries = new DeliveryTracker(30000);

    // El sikismasi bitmeden kimlik baskasi tarafindan alinamaz
    synchronized boolean reserve(String id, ClientHandler handler){
        return !clients.containsKey(id) && waiting.putIfAbsent(id, handler) == null;
    }

    public synchronized boolean register(String id, ClientHandler handler){
        if(waiting.containsKey(id) && !waiting.remove(id, handler)) return false;
        return clients.putIfAbsent(id, handler) == null;
    }

    public synchronized ClientHandler find(String id){
        return clients.get(id);
    }

    public synchronized void remove(String id, ClientHandler handler){
        waiting.remove(id, handler);
        clients.remove(id, handler);
    }
}
