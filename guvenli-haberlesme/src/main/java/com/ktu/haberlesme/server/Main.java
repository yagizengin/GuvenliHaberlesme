package com.ktu.haberlesme.server;

import java.io.IOException;

import com.ktu.haberlesme.util.Logger;

public class Main {
    public static void main(String[] args){
        if(args.length > 1 || args.length == 1 && !args[0].equals("--mode=plain") && !args[0].equals("--mode=secure")){
            Logger.warn("Usage: Main [--mode=secure|--mode=plain]");
            return;
        }

        boolean secure = args.length == 0 || args[0].equals("--mode=secure");
        TcpServer server = new TcpServer(1881, secure);
        try{
            server.start();
        } catch(IOException e){
            Logger.error("Server failed", e);
        }
    }
}
