package model;

/**
 * Bir tavuğun yaşam döngüsündeki olası durumlar.
 * <p>
 * Durum geçişleri:
 * <pre>
 *   FULL ──(T bitti)──▶ HUNGRY ──(EDF ile yemliğe alındı)──▶ EATING ──(C tamamlandı)──▶ FULL
 *                         │  ▲                                  │
 *                         │  └──(0 sn yiyip kovuldu)────────────┤
 *                         │                                     └──(≥1 sn yiyip kovuldu)──▶ FULL (kısmi T)
 *                         └──(S bitti / deadline kaçtı)──▶ DEAD
 * </pre>
 */
public enum ChickenState {

    /** Tok: T süresi geri sayılıyor. */
    FULL("TOK"),

    /** Acıktı: yemlik kuyruğunda bekliyor, S (ölüm eşiği) geri sayılıyor. */
    HUNGRY("ACIKTI"),

    /** Yemlikte yemek yiyor: yeme süresi C'ye doğru ilerliyor. */
    EATING("YİYOR"),

    /** Öldü: S süresi dolmadan yemliğe alınamadı (deadline miss). */
    DEAD("ÖLÜ");

    private final String label;

    ChickenState(String label) {
        this.label = label;
    }

    /** Arayüzde gösterilecek Türkçe etiket. */
    public String getLabel() {
        return label;
    }
}
