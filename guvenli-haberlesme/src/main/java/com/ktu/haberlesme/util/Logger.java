package com.ktu.haberlesme.util;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

public final class Logger {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
    private static final boolean TRACE = Boolean.getBoolean("log.trace");

    private Logger(){}

    public static void info(String message){
        log("INFO", message);
    }

    public static void warn(String message){
        log("WARN", message);
    }

    public static void error(String message, Throwable cause){
        log("ERROR", message + " (" + cause.getClass().getSimpleName() + ")");
    }

    public static void trace(String message){
        if(TRACE) log("TRACE", message);
    }

    private static void log(String level, String message){
        var output = level.equals("ERROR") ? System.err : System.out;
        output.println("[" + LocalTime.now().format(TIME) + "][" + level + "] " + singleLine(message));
    }

    // Mesaj ekranda gorunsun ama loglara girmesin
    public static void displayText(String sender, String recipient, String text){
        System.out.println("[" + sender + "->" + recipient + "] " + singleLine(text));
    }

    private static String singleLine(String text){
        return text.replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]", " ");
    }
}
