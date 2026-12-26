// \Nealyen
package com.ktu.haberlesme.client;

import java.nio.file.Path;


 
// TcpClient bu metodları arka plandaki okuma parçacığından çeker
//gelen mesaj , hata ve baglanti kopmalari için kullanilacak olan arayüz
    
public interface ClientListener {
    
    // Başka bir kullanıcıdan metin mesaji geldi 
    void onMessage(String from, String text);

    // Sunucu bir hata kodu döndürdü 
    void onServerError(String code);

    // Bağlantı kapandı , kullanici kendi cikarsa reason null olur  
    void onDisconnected(String reason);


    // Şifreli yollanan metin alıcıya ulaştı 
    default void onTextDelivered(String to, String text) {}

    // Şifreli yollanan metin ulaşmadı , yazılmazsa sadece hata kodu döner
    default void onTextFailed(String to, String text, String code) {
        onServerError(code);
    }

    // default = PDF göstermeyen sınıflar bu iki metodu yazmak zorunda kalmaz

    // PDF sağlam geldi ve kaydedildi , file kaydedilen dosyanın yeridir 
    default void onPdfReceived(String from, Path file) {}

    // PDF alınamadı , hiçbir şey kaydedilmedi 
    default void onPdfFailed(String from, String fileName, String reason) {}



    
    // Şifreli yollanan PDF alıcıda kaydedildi 
    default void onPdfDelivered(String to, Path file) {}

    // Şifreli yollanan PDF ulaşmadı , yazılmazsa sadece hata kodu döner
    default void onPdfNotDelivered(String to, Path file, String code) {
        onServerError(code);
    }

}
