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


    // default = PDF göstermeyen sınıflar bu iki metodu yazmak zorunda kalmaz

    // PDF sağlam geldi ve kaydedildi , file kaydedilen dosyanın yeridir 
    default void onPdfReceived(String from, Path file) {}

    // PDF alınamadı , hiçbir şey kaydedilmedi 
    default void onPdfFailed(String from, String fileName, String reason) {}

}
