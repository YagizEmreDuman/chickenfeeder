package model;

import monitor.FeederMonitor;

/**
 * Bağımsız bir {@link Thread} olarak yaşayan tavuk.
 *
 * <h2>Zaman modeli</h2>
 * Simülasyon saniyeleri (tik) global bir başlangıç anına hizalıdır: k. tik,
 * {@code simStart + k * 1 sn} anıdır. Her tavuk thread'i kendi saniyelik adımını
 * işlemek için monitor üzerinde {@code Condition.await(...)} ile bir sonraki tik
 * anına kadar bekler.
 *
 * <h2>Erken uyanma (signalAll) hatasına karşı koruma</h2>
 * Sayaçlar ({@code remainingT}, {@code remainingS}, {@code eatenSeconds}) hiçbir zaman
 * "her uyanışta 1 azalt/artır" mantığıyla değiştirilmez. Her fazın başladığı tik
 * ({@code phaseStartTick}) saklanır ve değerler <i>gerçekten geçen</i> tik sayısından
 * hesaplanır: {@code geçen = tik - phaseStartTick}. Böylece bir thread kaç kez
 * erken uyanırsa uyansın sayaçlar kaymaz.
 *
 * <h2>Eşzamanlılık</h2>
 * Değişken alanlar yalnızca {@link FeederMonitor} kilidi tutulurken değiştirilir;
 * aşağıdaki geçiş metotları kilidin tutulduğunu doğrular.
 */
public class Chicken extends Thread {

    private final ChickenConfig config;
    private final FeederMonitor monitor;

    // ---- Aşağıdaki alanlar yalnızca monitor kilidi altında değiştirilir ----
    private volatile ChickenState state = ChickenState.FULL;
    private int remainingT;            // kalan tokluk (sn)
    private int remainingS;            // ölüme kalan süre (sn)
    private int eatenSeconds;          // bu öğünde yemlikte geçen süre (sn)
    private int currentFullDuration;   // bu tokluk fazının süresi (tam öğünde T, kısmi öğünde T_yeni)
    private int hungerBaseS;           // açlık fazı başladığında (ya da devam ettiğinde) kalan S
    private int phaseStartTick;        // içinde bulunulan fazın başladığı simülasyon saniyesi
    private long absoluteDeadline = Long.MAX_VALUE; // mutlak deadline (epoch ms) – EDF anahtarı
    private int deadlineSecond = -1;   // aynı deadline'ın simülasyon saniyesi karşılığı (gösterim için)
    private boolean queued;            // EDF bekleme kuyruğunda mı?

    // ---- İstatistikler ----
    private int deathSecond = -1;
    private int minRemainingS;
    private int preemptedCount;
    private int completedMeals;
    private int partialMeals;

    public Chicken(ChickenConfig config, FeederMonitor monitor) {
        super("Tavuk-" + config.getId());
        setDaemon(true);
        this.config = config;
        this.monitor = monitor;
        this.currentFullDuration = config.getFullTime();
        this.remainingT = config.getFullTime();
        this.remainingS = config.getStarveTime();
        this.hungerBaseS = config.getStarveTime();
        this.minRemainingS = config.getStarveTime();
        this.phaseStartTick = 0;
    }

    /**
     * Tavuğun yaşam döngüsü: her simülasyon saniyesinde bir kez uyanır ve o saniyeye
     * ait adımı (tokluk geri sayımı, açlık geri sayımı, yeme ilerlemesi) monitor
     * üzerinden atomik olarak işler. Yemliğe kabul ve kovulma EDF kararıyla monitor
     * tarafından yapılır (hand-off); tavuk bir sonraki adımında yeni durumunu görür.
     */
    @Override
    public void run() {
        try {
            for (int tick = 1; tick <= FeederMonitor.SIMULATION_SECONDS; tick++) {
                if (!monitor.awaitTick(tick)) {
                    return; // simülasyon durduruldu / bitti
                }
                if (!monitor.processTick(this, tick)) {
                    return; // tavuk öldü ya da simülasyon sona erdi
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // Sıfırla: thread temiz biçimde sonlanır
        }
    }

    // =====================================================================
    //  Durum geçişleri (yalnızca FeederMonitor tarafından, kilit altında)
    // =====================================================================

    /** FULL fazında verilen tik için kalan tokluğu hesaplar. Tokluk bittiyse true. */
    public boolean updateFull(int tick) {
        requireLock();
        remainingT = Math.max(0, currentFullDuration - elapsed(tick));
        return remainingT == 0;
    }

    /** Tavuk acıkır: S geri sayımı başlar ve mutlak deadline belirlenir. */
    public void becomeHungry(int tick, long absoluteDeadlineMillis) {
        requireLock();
        state = ChickenState.HUNGRY;
        phaseStartTick = tick;
        remainingT = 0;
        eatenSeconds = 0;
        hungerBaseS = config.getStarveTime();
        remainingS = hungerBaseS;
        setAbsoluteDeadline(absoluteDeadlineMillis);
        deadlineSecond = tick + config.getStarveTime();
    }

    /** HUNGRY fazında verilen tikte ölüme kalan süre (gerçek geçen süreden hesaplanır). */
    public int remainingSAt(int tick) {
        return Math.max(0, hungerBaseS - elapsed(tick));
    }

    /** HUNGRY fazında kalan S'yi günceller. S sıfıra ulaştıysa (deadline kaçtı) true. */
    public boolean updateHungry(int tick) {
        requireLock();
        remainingS = remainingSAt(tick);
        minRemainingS = Math.min(minRemainingS, remainingS);
        return remainingS == 0;
    }

    /**
     * Tavuk yemliğe alınır. Yemek yerken açlık sayacı (S) dondurulur; mutlak deadline
     * ise EDF/preemption karşılaştırmaları için korunur.
     */
    public void startEating(int tick) {
        requireLock();
        remainingS = remainingSAt(tick); // kabul anındaki gerçek kalan S
        minRemainingS = Math.min(minRemainingS, remainingS);
        state = ChickenState.EATING;
        phaseStartTick = tick;
        eatenSeconds = 0;
    }

    /** EATING fazında verilen tikte yemlikte geçen gerçek süre (en fazla C). */
    public int eatenAt(int tick) {
        return Math.min(config.getEatTime(), elapsed(tick));
    }

    /** EATING fazında yeme ilerlemesini günceller. C tamamlandıysa true. */
    public boolean updateEating(int tick) {
        requireLock();
        eatenSeconds = eatenAt(tick);
        return eatenSeconds >= config.getEatTime();
    }

    /** Tam öğün tamamlandı: tavuk T süresi boyunca tok kalır. */
    public void finishMeal(int tick) {
        requireLock();
        eatenSeconds = config.getEatTime();
        completedMeals++;
        enterFull(tick, config.getFullTime());
    }

    /**
     * Tavuk yemlikten kovulur (preemption).
     * <ul>
     *   <li>En az 1 sn yediyse orantılı tokluk kazanır:
     *       {@code T_yeni = max(1, round(eatenSeconds / C * T))} ve FULL olur.</li>
     *   <li>Hiç yiyemediyse HUNGRY kalır; açlık sayacı sıfırlanmaz ve mutlak
     *       deadline değişmez (kuyruğa aynı anahtarla geri döner).</li>
     * </ul>
     *
     * @return kovulma anına kadar yenen süre (sn)
     */
    public int preempt(int tick) {
        requireLock();
        int eaten = eatenAt(tick);
        eatenSeconds = eaten;
        preemptedCount++;
        if (eaten >= 1) {
            int newT = Math.max(1, (int) Math.round(((double) eaten / config.getEatTime()) * config.getFullTime()));
            partialMeals++;
            enterFull(tick, newT);
        } else {
            state = ChickenState.HUNGRY;
            hungerBaseS = remainingS; // donmuş değerden geri sayım devam eder
            phaseStartTick = tick;
        }
        return eaten;
    }

    /** S süresi doldu: tavuk ölür. */
    public void die(int tick) {
        requireLock();
        state = ChickenState.DEAD;
        remainingS = 0;
        remainingT = 0;
        minRemainingS = 0;
        deathSecond = tick;
        phaseStartTick = tick;
    }

    /** EDF kuyruğuna girildiğini / çıkıldığını işaretler. */
    public void setQueued(boolean queued) {
        requireLock();
        this.queued = queued;
    }

    private void enterFull(int tick, int duration) {
        state = ChickenState.FULL;
        currentFullDuration = duration;
        remainingT = duration;
        remainingS = config.getStarveTime();
        hungerBaseS = config.getStarveTime();
        phaseStartTick = tick;
        absoluteDeadline = Long.MAX_VALUE; // kuyrukta değil; anahtar güvenle sıfırlanabilir
        deadlineSecond = -1;
    }

    /** Kuyruktaki bir tavuğun sıralama anahtarı ASLA değiştirilemez (PriorityQueue bütünlüğü). */
    private void setAbsoluteDeadline(long deadlineMillis) {
        if (queued) {
            throw new IllegalStateException(getName() + " kuyruktayken deadline değiştirilemez!");
        }
        this.absoluteDeadline = deadlineMillis;
    }

    private int elapsed(int tick) {
        return Math.max(0, tick - phaseStartTick);
    }

    private void requireLock() {
        if (!monitor.isLockHeldByCurrentThread()) {
            throw new IllegalStateException("Tavuk durumu yalnızca monitor kilidi altında değiştirilebilir.");
        }
    }

    // =====================================================================
    //  Sorgular
    // =====================================================================

    /**
     * Verilen saniyedeki yüzdelik doygunluk (-100 .. +100). Değer, faz başlangıcından
     * hesaplandığından o saniyenin geçişleri henüz işlenmemiş olsa bile süreklidir.
     */
    public double saturationAt(int tick) {
        int el = elapsed(tick);
        int c = config.getEatTime();
        int t = config.getFullTime();
        int s = config.getStarveTime();
        return switch (state) {
            case FULL -> 100.0 * Math.max(0, currentFullDuration - el) / t;
            case HUNGRY -> -100.0 * (s - Math.max(0, hungerBaseS - el)) / s;
            case EATING -> 100.0 * Math.min(c, el) / c;
            case DEAD -> -100.0;
        };
    }

    /** UI için tutarlı, değişmez anlık görüntü (monitor kilidi altında alınmalıdır). */
    public Snapshot snapshot() {
        return new Snapshot(config, state, eatenSeconds, remainingT, remainingS, currentFullDuration,
                deadlineSecond, deathSecond, minRemainingS, preemptedCount, completedMeals, partialMeals);
    }

    public ChickenConfig getConfig() {
        return config;
    }

    public int getChickenId() {
        return config.getId();
    }

    /** Not: Thread#getState() ile karışmaması için farklı isimlendirilmiştir. */
    public ChickenState getChickenState() {
        return state;
    }

    public long getAbsoluteDeadline() {
        return absoluteDeadline;
    }

    public int getDeadlineSecond() {
        return deadlineSecond;
    }

    public boolean isQueued() {
        return queued;
    }

    public int getRemainingS() {
        return remainingS;
    }

    public int getDeathSecond() {
        return deathSecond;
    }

    public int getMinRemainingS() {
        return minRemainingS;
    }

    public int getPreemptedCount() {
        return preemptedCount;
    }

    public int getCompletedMeals() {
        return completedMeals;
    }

    public int getPartialMeals() {
        return partialMeals;
    }

    /** Bir tavuğun belirli bir andaki durumunun değişmez kopyası. */
    public record Snapshot(ChickenConfig config, ChickenState state, int eatenSeconds, int remainingT,
                           int remainingS, int currentFullDuration, int deadlineSecond, int deathSecond,
                           int minRemainingS, int preemptedCount, int completedMeals, int partialMeals) {
    }
}
