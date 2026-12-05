# Kesintili (Preemptive) EDF Çizelgelemeli Tavuk Çiftliği Simülasyonu

**İstanbul Sabahattin Zaim Üniversitesi — Bilgisayar Mühendisliği Bölümü**  
**Ders:** BIM321 — Gerçek Zamanlı Programlama  
**Öğrenci:** Yağız Emre Duman (`030124035`)  
**Öğretim Üyesi:** Dr. Öğr. Üyesi Özgür Sağlam  

---

## Proje Hakkında

Bu proje, kısıtlı kapasiteye sahip paylaşılan bir kaynağa eşzamanlı erişim talep eden gerçek zamanlı görevlerin **Kesintili En Yakın Bitiş Zamanı Önce (Preemptive Earliest Deadline First — EDF)** algoritması ile çizelgelenmesini modelleyen çoklu iş parçacıklı bir Java simülasyonudur.

Sistemde **10 bağımsız iş parçacığı (tavuk)** ve aynı anda en fazla **3 tavuk** alabilen paylaşılan bir **Yemlik (`FeederMonitor`)** yer alır. Simülasyon **90 saniye** boyunca 1 saniye hassasiyetle çalışır ve sonunda 10 tavuğun yüzdelik doygunluk geçmişini (`-%100` Açlıktan Ölüm ile `+%100` Tam Tokluk arası) çizen bir grafik üretir.

---

## Temel Özellikler

* **Preemptive EDF Çizelgeleme:** Bekleyen tavuklar mutlak bitiş zamanına (`absoluteDeadline`) göre `PriorityQueue` içinde sıralanır. Yemlik doluyken daha acil bir tavuk gelirse, içerideki en rahat tavuk kesintiye uğratılır (*preemption*).
* **Orantılı Tokluk Hesaplaması:** Masadan kovulan tavuk yediği yemi kaybetmez; yemlikte geçirdiği süre oranında kısmi tokluk ($T_{yeni}$) kazanır.
* **Güvenli Eşzamanlılık ve Zaman Hassasiyeti:** `ReentrantLock(true)` ve `Condition` (`stateChanged`) ile kritik bölge korunur; `System.nanoTime()` tabanlı bekleme döngüsü sayesinde *spurious wakeup* (erken uyanma) ve zaman kayması engellenir.
* **Canlı Java Swing Arayüzü:** 10 tavuk için anlık durum rengi (`TOK`, `ACIKTI`, `YİYOR`, `ÖLÜ`) ve 3 ayrı ilerleme çubuğu (`C`, `T`, `S`).
* **90 Saniyelik Grafik & PNG Dışa Aktarım:** Harici kütüphane gerektirmeden saf `Graphics2D` ile çizilen, lejant etkileşimli zaman-doygunluk grafiği.

---

## Proje Yapısı

```text
PreemptiveChickenFeeder/
├── src/
│   ├── Main.java                      # Uygulama giriş noktası (EDT başlatıcı)
│   ├── model/
│   │   ├── ChickenState.java          # FULL, HUNGRY, EATING, DEAD enum
│   │   ├── ChickenConfig.java         # C, T, S parametreleri ve 3 test veri seti
│   │   └── Chicken.java               # Bağımsız Thread yaşam döngüsü ve veri kaydı
│   ├── monitor/
│   │   └── FeederMonitor.java         # ReentrantLock & Condition tabanlı EDF monitörü
│   └── ui/
│       ├── SimulationFrame.java       # Ana pencere, senaryo seçici ve 90 sn sayacı
│       ├── ChickenPanel.java          # Tek tavuk kartı ve 3'lü ilerleme çubuğu
│       └── SaturationChartFrame.java  # 90 sn sonunda açılan çizgi grafiği ve PNG kaydı
└── README.md
```

---

## Kurulum ve Çalıştırma

Proje harici bir kütüphane gerektirmez; **JDK 17 veya üzeri** (JDK 25 LTS ile test edilmiştir) yeterlidir.

### 1. Derleme
```bash
javac -encoding UTF-8 -d bin src/model/*.java src/monitor/*.java src/ui/*.java src/Main.java
```

### 2. Çalıştırma
```bash
java -cp bin Main
```

Açılan arayüzde üst menüden istediğiniz senaryoyu seçip **Başlat** butonuna basarak 90 saniyelik simülasyonu başlatabilirsiniz.

---

## Test Senaryoları ve Deneysel Sonuçlar

| Test ID | Senaryo | Kaynak Kullanımı ($U$) | Toplam Kovulma | Tavuk Kaybı |
| :--- | :--- | :---: | :---: | :--- |
| **TC-01** | Standart Veri Seti | $U \approx 2.99 < 3.0$ | 14 | **0 / 10** |
| **TC-02** | Zorlayıcı Senaryo (`T0 S=10, T2 S=11, T8 S=12`) | $U \approx 2.99 < 3.0$ | 5 | **0 / 10** *(En kritik: T4 -%78,6)* |
| **TC-03** | Aşırı Yük / Stres Testi | $U \approx 4.45 > 3.0$ | 0 | **4 / 10** *(T6, T7, T3, T1)* |

---

## Lisans

Bu proje akademik amaçlı olarak BIM321 Gerçek Zamanlı Programlama dersi kapsamında geliştirilmiştir.