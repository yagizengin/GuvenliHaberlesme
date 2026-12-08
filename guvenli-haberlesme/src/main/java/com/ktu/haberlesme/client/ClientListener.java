// \Nealyen
package com.ktu.haberlesme.client;


 
// TcpClient bu metodları arka plandaki okuma parçacığından çeker
//gelen mesaj , hata ve baglanti kopmalari için kullanilacak olan arayüz
    
public interface ClientListener {
    
    /** Başka bir kullanıcıdan metin mesaji geldi */
    void onMessage(String from, String text);

    /** Sunucu bir hata kodu döndürdü */
    void onServerError(String code);

    /** Bağlantı kapandı , kullanici kendi cikarsa reason null olur  */
    void onDisconnected(String reason);
}
