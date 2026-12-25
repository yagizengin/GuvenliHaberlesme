package com.ktu.haberlesme.server;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;

import com.ktu.haberlesme.util.Logger;

public class TcpServer {
    private final int port;
    private final boolean secure;
    private final ClientRegistry registry = new ClientRegistry();

    public TcpServer(int port) {
        this(port, true);
    }

    public TcpServer(int port, boolean secure){
        this.port = port;
        this.secure = secure;
    }

    public void start() throws IOException {
        try (ServerSocket listener = new ServerSocket(port)){
            Logger.info("Listening on port " + port + (secure ? " (secure)" : " (plain)"));
            while(true){
                Socket client = listener.accept();
                ClientHandler handler = new ClientHandler(client, registry, secure);
                Logger.info("Client connected " + client.getRemoteSocketAddress());

                Thread thread = new Thread(handler);
                thread.start();
            }
        }
    }
}
