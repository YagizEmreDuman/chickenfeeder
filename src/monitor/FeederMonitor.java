package monitor;

import model.Chicken;
import model.ChickenConfig;
import model.ChickenState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Aynı anda en fazla {@value #CAPACITY} tavuk alabilen paylaşılan yemlik (Monitor).
 *
 * <h2>Çizelgeleme: Kesintili (Preemptive) EDF</h2>
 * <ol>
 *   <li>Aç tavuklar mutlak deadline'a göre sıralı bir {@link PriorityQueue}'da bekler.</li>
 *   <li>Boş yer varsa deadline'ı en yakın tavuk yemliğe alınır.</li>
 *   <li>Yemlik doluysa ve kuyruğun başındaki tavuğun deadline'ı yemlikteki en rahat
 *       (deadline'ı en uzak) tavuğunkinden kesin olarak daha yakınsa, en rahat tavuk
 *       kovulur ve acil tavuk içeri alınır.</li>
 * </ol>
 *
 * <h2>Senkronizasyon</h2>
 * Tüm paylaşılan durum adil bir {@code ReentrantLock(true)} ile korunur. Thread'ler
 * {@link Condition#await(long, TimeUnit)} ile bekler; {@code signalAll()} sebebiyle
 * erken uyandıklarında kalan süre {@link System#nanoTime()} ile yeniden hesaplanır ve
 * hiçbir sayaç değiştirilmez.
 *
 * <h2>Deterministik tik işleme</h2>
 * Her saniyede önce hayattaki tüm tavuk thread'leri kendi adımlarını işler (acıkma,
 * doyma, ölüm); EDF kararı ({@link #dispatch(int)}) ancak son tavuk da adımını
 * tamamladığında <i>bir kez</i> verilir. Böylece sonuç, thread'lerin işletim sistemi
 * tarafından hangi sırayla uyandırıldığına bağlı değildir.
 */
public class FeederMonitor {

    public static final int CAPACITY = 3;
    public static final int SIMULATION_SECONDS = 90;

    private static final long TICK_NANOS = TimeUnit.SECONDS.toNanos(1);
    /** Grafik örneği, tikten bu kadar sonra alınır (tavuk thread'leri o saniyeyi işlemiş olur). */
    private static final long SAMPLE_OFFSET_NANOS = TimeUnit.MILLISECONDS.toNanos(150);
    /** Thread'lerin hazırlanması için başlangıçtaki küçük gecikme. */
    private static final long START_DELAY_NANOS = TimeUnit.MILLISECONDS.toNanos(300);

    /** EDF sıralaması: önce mutlak deadline, eşitlikte tavuk numarası (deterministik). */
    private static final Comparator<Chicken> EDF_ORDER =
            Comparator.comparingLong(Chicken::getAbsoluteDeadline).thenComparingInt(Chicken::getChickenId);

    private final ReentrantLock lock = new ReentrantLock(true);
    private final Condition stateChanged = lock.newCondition();
    private final PriorityQueue<Chicken> waitQueue = new PriorityQueue<>(EDF_ORDER);
    private final List<Chicken> eating = new ArrayList<>(CAPACITY);
    private final List<Chicken> chickens = new ArrayList<>();
    private final ChickenConfig.Scenario scenario;
    private final double[][] saturation; // [tavuk][saniye] -> -100 .. +100
    private final Queue<String> pendingEvents = new ConcurrentLinkedQueue<>();

    private volatile Consumer<Result> finishListener;
    private volatile boolean started;
    private volatile boolean running;
    private volatile boolean finished;
    private volatile int currentSecond;

    // Aşağıdakiler start() içinde, thread'ler başlatılmadan önce yazılır
    // (Thread.start() happens-before garantisi sayesinde tüm thread'ler doğru değeri görür).
    private long simStartNanos;
    private long simStartMillis;
    private Thread clockThread;

    // Kilit altında korunan sayaçlar
    private int totalPreemptions;
    private int deadlineMisses;
    private boolean dirty; // bu kilit oturumunda durum değişti mi? (signalAll için)

    // Saniye bazlı EDF karar senkronizasyonu (kilit altında)
    private int currentTick;        // adımları işlenmekte olan saniye
    private int arrivals;           // bu saniyede adımını işlemiş tavuk sayısı
    private int expectedArrivals;   // bu saniyenin başında hayatta olan tavuk sayısı
    private int lastDispatchedTick; // EDF kararının verildiği son saniye

    public FeederMonitor(ChickenConfig.Scenario scenario) {
        this.scenario = scenario;
        for (ChickenConfig cfg : scenario.createConfigs()) {
            chickens.add(new Chicken(cfg, this));
        }
        this.saturation = new double[chickens.size()][SIMULATION_SECONDS + 1];
    }

    // =====================================================================
    //  Yaşam döngüsü
    // =====================================================================

    /** Simülasyonu başlatır: saat thread'i ve 10 tavuk thread'i çalışmaya başlar. */
    public void start() {
        lock.lock();
        try {
            if (started) {
                throw new IllegalStateException("Bu simülasyon zaten başlatıldı.");
            }
            started = true;
            running = true;
            simStartNanos = System.nanoTime() + START_DELAY_NANOS;
            simStartMillis = System.currentTimeMillis() + TimeUnit.NANOSECONDS.toMillis(START_DELAY_NANOS);
            log(0, "Simülasyon başladı - %s (kapasite: %d, süre: %d sn)",
                    scenario.getTitle(), CAPACITY, SIMULATION_SECONDS);
        } finally {
            lock.unlock();
        }
        clockThread = new Thread(this::runClock, "Simulasyon-Saati");
        clockThread.setDaemon(true);
        clockThread.start();
        for (Chicken c : chickens) {
            c.start();
        }
    }

    /** Simülasyonu yarıda keser (Sıfırla). Tüm thread'ler uyandırılır ve sonlanır. */
    public void stop() {
        lock.lock();
        try {
            if (!running) {
                return;
            }
            running = false;
            stateChanged.signalAll();
        } finally {
            lock.unlock();
        }
        if (clockThread != null) {
            clockThread.interrupt();
        }
        for (Chicken c : chickens) {
            c.interrupt();
        }
    }

    public void setFinishListener(Consumer<Result> listener) {
        this.finishListener = listener;
    }

    public boolean isStarted() {
        return started;
    }

    public boolean isRunning() {
        return running;
    }

    public boolean isFinished() {
        return finished;
    }

    public ChickenConfig.Scenario getScenario() {
        return scenario;
    }

    public boolean isLockHeldByCurrentThread() {
        return lock.isHeldByCurrentThread();
    }

    // =====================================================================
    //  Zamanlama (erken uyanmaya dayanıklı bekleme)
    // =====================================================================

    /** Verilen simülasyon saniyesinin başlangıç anına kadar bekler. */
    public boolean awaitTick(int tick) throws InterruptedException {
        return awaitUntil(tickNanos(tick));
    }

    /**
     * Mutlak bir {@code System.nanoTime()} anına kadar bekler.
     * <p>
     * {@code signalAll()} nedeniyle erken uyanılırsa döngü kalan nanosaniyeyi
     * yeniden hesaplayıp beklemeye devam eder. Burada hiçbir sayaç azaltılmaz/artırılmaz;
     * bu yüzden bir saniye içinde birden fazla saniye düşmesi mümkün değildir.
     *
     * @return hedef ana ulaşıldıysa true, simülasyon durdurulduysa false
     */
    private boolean awaitUntil(long targetNanos) throws InterruptedException {
        lock.lock();
        try {
            while (running) {
                long remaining = targetNanos - System.nanoTime();
                if (remaining <= 0) {
                    return true;
                }
                // En fazla 1 sn'lik parçalar halinde bekle (erken dönüş güvenli).
                stateChanged.await(Math.min(remaining, TICK_NANOS), TimeUnit.NANOSECONDS);
            }
            return false;
        } finally {
            lock.unlock();
        }
    }

    private long tickNanos(int tick) {
        return simStartNanos + tick * TICK_NANOS;
    }

    // =====================================================================
    //  Tavuk adımları
    // =====================================================================

    /**
     * Bir tavuğun verilen saniyeye ait adımını atomik olarak işler.
     * <p>
     * Aynı saniyede uyanan tavukların sırası işletim sistemine bağlıdır. Sonucun bu
     * sıraya bağlı olmaması için EDF kararı ({@link #dispatch(int)}), o saniyede hayatta
     * olan <b>tüm</b> tavuklar kendi adımlarını (acıkma, doyma, ölüm) işledikten sonra
     * bir kez verilir. Böylece aynı saniyede acıkan tavuklar arasında "önce gelen
     * girer, sonra kovulur" türünden yapay kesintiler oluşmaz.
     *
     * @return tavuk hayattaysa ve simülasyon sürüyorsa true
     */
    public boolean processTick(Chicken c, int tick) {
        lock.lock();
        try {
            if (!running) {
                return false;
            }
            beginTick(tick);
            switch (c.getChickenState()) {
                case FULL -> {
                    if (c.updateFull(tick)) {
                        becomeHungry(c, tick);
                    }
                }
                case HUNGRY -> {
                    if (c.updateHungry(tick)) {
                        killChicken(c, tick);
                    }
                }
                case EATING -> {
                    if (c.updateEating(tick)) {
                        completeMeal(c, tick);
                    }
                }
                case DEAD -> {
                    // ölü tavuk için yapılacak bir şey yok
                }
            }
            arrivals++;
            // Son gelen tavuk EDF kararını verir. Saniyesi zaten karara bağlanmış geç
            // kalan bir tavuk varsa (aşırı yük durumu) karar hemen yeniden verilir.
            if (arrivals >= expectedArrivals || tick <= lastDispatchedTick) {
                lastDispatchedTick = Math.max(lastDispatchedTick, tick);
                dispatch(tick);
            }
            signalIfChanged();
            return c.getChickenState() != ChickenState.DEAD;
        } finally {
            lock.unlock();
        }
    }

    /** Yeni bir saniyeye geçildiğinde sayaçları hazırlar (kilit altında). */
    private void beginTick(int tick) {
        if (tick > currentTick) {
            if (lastDispatchedTick < currentTick) {
                // Önceki saniyenin kararı herhangi bir sebeple verilmediyse şimdi ver
                lastDispatchedTick = currentTick;
                dispatch(currentTick);
            }
            currentTick = tick;
            arrivals = 0;
            expectedArrivals = 0;
            for (Chicken ch : chickens) {
                if (ch.getChickenState() != ChickenState.DEAD) {
                    expectedArrivals++;
                }
            }
        }
    }

    /** Tavuk acıkır, mutlak deadline'ı hesaplanır ve EDF kuyruğuna girer. */
    private void becomeHungry(Chicken c, int tick) {
        int s = c.getConfig().getStarveTime();
        // Mutlak deadline = (bu saniyenin gerçek anı) + S * 1000 ms
        long absoluteDeadline = simStartMillis + tick * 1000L + s * 1000L;
        c.becomeHungry(tick, absoluteDeadline);
        enqueue(c);
        log(tick, "%s ACIKTI -> EDF kuyruğuna girdi (S=%d sn, deadline: t=%d)", name(c), s, c.getDeadlineSecond());
        dirty = true;
    }

    /**
     * EDF + kesinti karar mekanizması. Kilit altında çağrılır.
     * <ol>
     *   <li>Kuyrukta S'si bitmiş tavuklar ölür (deadline miss).</li>
     *   <li>C süresi dolan tavuklar öğünü tamamlar ve yer açar.</li>
     *   <li>Boş yerler EDF sırasıyla doldurulur.</li>
     *   <li>Yemlik doluysa daha acil bekleyen için en rahat yiyen kovulur.</li>
     * </ol>
     */
    private void dispatch(int tick) {
        // 1) Deadline'ı kaçıranlar (kuyruk üzerinde gezinirken silmemek için önce topla)
        List<Chicken> expired = new ArrayList<>();
        for (Chicken w : waitQueue) {
            if (w.remainingSAt(tick) <= 0) {
                expired.add(w);
            }
        }
        for (Chicken w : expired) {
            killChicken(w, tick);
        }

        // 2) Öğünü tamamlananlar
        for (Chicken e : new ArrayList<>(eating)) {
            if (e.eatenAt(tick) >= e.getConfig().getEatTime()) {
                completeMeal(e, tick);
            }
        }

        // 3) Boş yerleri EDF sırasıyla doldur
        while (eating.size() < CAPACITY && !waitQueue.isEmpty()) {
            admit(dequeue(), tick);
        }

        // 4) Kesintili (preemptive) EDF
        while (!waitQueue.isEmpty() && eating.size() == CAPACITY) {
            Chicken urgent = waitQueue.peek();
            Chicken relaxed = mostRelaxedEater();
            if (urgent.getAbsoluteDeadline() < relaxed.getAbsoluteDeadline()) {
                preempt(relaxed, urgent, tick);
                admit(dequeue(), tick);
            } else {
                break;
            }
        }
    }

    /** Yemlikteki, mutlak deadline'ı en uzak (en rahat) tavuk. */
    private Chicken mostRelaxedEater() {
        return Collections.max(eating, EDF_ORDER);
    }

    private void enqueue(Chicken c) {
        c.setQueued(true); // artık deadline (sıralama anahtarı) değiştirilemez
        waitQueue.add(c);
    }

    private Chicken dequeue() {
        Chicken c = waitQueue.poll();
        if (c != null) {
            c.setQueued(false);
        }
        return c;
    }

    private void admit(Chicken c, int tick) {
        c.startEating(tick);
        eating.add(c);
        log(tick, "%s YEMLİĞE GİRDİ (kalan S=%d sn, deadline: t=%d) [yemlik %d/%d]",
                name(c), c.getRemainingS(), c.getDeadlineSecond(), eating.size(), CAPACITY);
        dirty = true;
    }

    private void completeMeal(Chicken c, int tick) {
        eating.remove(c);
        c.finishMeal(tick);
        log(tick, "%s tam doydu (C=%d sn) -> TOK, T=%d sn", name(c),
                c.getConfig().getEatTime(), c.getConfig().getFullTime());
        dirty = true;
    }

    private void preempt(Chicken victim, Chicken urgent, int tick) {
        eating.remove(victim);
        int eaten = victim.preempt(tick);
        totalPreemptions++;
        if (victim.getChickenState() == ChickenState.HUNGRY) {
            enqueue(victim); // deadline değişmeden kuyruğa geri döner
            log(tick, "KESİNTİ: %s (deadline t=%d) yemlikten kovuldu, %s (deadline t=%d) için. "
                            + "Hiç yiyemedi -> ACIKTI olarak beklemeye devam (kalan S=%d sn)",
                    name(victim), victim.getDeadlineSecond(), name(urgent), urgent.getDeadlineSecond(),
                    victim.getRemainingS());
        } else {
            log(tick, "KESİNTİ: %s yemlikten kovuldu, %s (deadline t=%d) için. "
                            + "%d/%d sn yedi -> kısmi tokluk T_yeni=%d sn",
                    name(victim), name(urgent), urgent.getDeadlineSecond(), eaten,
                    victim.getConfig().getEatTime(), victim.snapshot().currentFullDuration());
        }
        dirty = true;
    }

    private void killChicken(Chicken c, int tick) {
        if (c.isQueued()) {
            waitQueue.remove(c);
            c.setQueued(false);
        }
        eating.remove(c);
        c.die(tick);
        deadlineMisses++;
        log(tick, "%s ÖLDÜ! (S=%d sn doldu - deadline kaçırıldı)", name(c), c.getConfig().getStarveTime());
        dirty = true;
    }

    private void signalIfChanged() {
        if (dirty) {
            dirty = false;
            stateChanged.signalAll();
        }
    }

    // =====================================================================
    //  Simülasyon saati: örnekleme ve 90. saniyede bitiş
    // =====================================================================

    /**
     * Her saniye (0..90) tüm tavukların doygunluk yüzdesini kaydeder. 90. saniyede
     * simülasyonu bitirir, raporu üretir ve dinleyiciyi (UI) bilgilendirir.
     * Tüm tavuklar ölse bile saat 90 saniyeye kadar ilerlemeye devam eder.
     */
    private void runClock() {
        try {
            for (int second = 0; second <= SIMULATION_SECONDS; second++) {
                if (!awaitUntil(tickNanos(second) + SAMPLE_OFFSET_NANOS)) {
                    return;
                }
                Result finalResult = null;
                lock.lock();
                try {
                    if (!running) {
                        return;
                    }
                    if (lastDispatchedTick < second) {
                        // Yedek: bir tavuk thread'i gecikmişse o saniyenin kararını saat verir
                        lastDispatchedTick = second;
                        dispatch(second);
                    }
                    currentSecond = second;
                    for (int i = 0; i < chickens.size(); i++) {
                        saturation[i][second] = chickens.get(i).saturationAt(second);
                    }
                    if (second == SIMULATION_SECONDS) {
                        running = false;
                        finished = true;
                        log(second, "Simülasyon tamamlandı (%d sn).", SIMULATION_SECONDS);
                        finalResult = buildResult();
                        dirty = true;
                    }
                    signalIfChanged();
                } finally {
                    lock.unlock();
                }
                if (finalResult != null) {
                    // Rapor ve dinleyici çağrısı kilit DIŞINDA yapılır (deadlock riski yok).
                    System.out.println(finalResult.report());
                    Consumer<Result> listener = finishListener;
                    if (listener != null) {
                        listener.accept(finalResult);
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // =====================================================================
    //  Raporlama
    // =====================================================================

    /** "Ölüm tehlikesi atlattı" eşiği: S'nin %25'i veya en az 1 sn. */
    private static boolean isCritical(int minRemainingS, int s) {
        return minRemainingS <= Math.max(1, (int) Math.ceil(s * 0.25));
    }

    private Result buildResult() {
        String sep = "=".repeat(72);
        StringBuilder sb = new StringBuilder();
        sb.append(sep).append('\n');
        sb.append("  SİMÜLASYON RAPORU - ").append(scenario.getTitle()).append('\n');
        sb.append(sep).append('\n');
        sb.append(String.format("Süre: %d sn | Yemlik kapasitesi: %d | Çizelgeleme: Kesintili EDF%n",
                SIMULATION_SECONDS, CAPACITY));
        sb.append(String.format("Toplam kovulma (preemption): %d%n", totalPreemptions));
        sb.append(String.format("Ölen tavuk (deadline miss): %d / %d%n", deadlineMisses, chickens.size()));

        sb.append("\n--- Ölen Tavuklar ---\n");
        List<Chicken> dead = new ArrayList<>();
        List<Chicken> alive = new ArrayList<>();
        for (Chicken c : chickens) {
            (c.getChickenState() == ChickenState.DEAD ? dead : alive).add(c);
        }
        dead.sort(Comparator.comparingInt(Chicken::getDeathSecond).thenComparingInt(Chicken::getChickenId));
        if (dead.isEmpty()) {
            sb.append("Hiçbir tavuk ölmedi.\n");
        }
        for (Chicken c : dead) {
            sb.append(String.format("  %-9s -> %2d. saniyede öldü (C=%d, T=%d, S=%d)%n", name(c),
                    c.getDeathSecond(), c.getConfig().getEatTime(), c.getConfig().getFullTime(),
                    c.getConfig().getStarveTime()));
        }

        sb.append("\n--- Hayatta Kalanlar: Görülen En Düşük Kalan S (Ölüm Tehlikesi) ---\n");
        alive.sort(Comparator.comparingDouble((Chicken c) ->
                (double) c.getMinRemainingS() / c.getConfig().getStarveTime()).thenComparingInt(Chicken::getChickenId));
        if (alive.isEmpty()) {
            sb.append("Hayatta kalan tavuk yok.\n");
        }
        for (Chicken c : alive) {
            int s = c.getConfig().getStarveTime();
            int min = c.getMinRemainingS();
            sb.append(String.format("  %-9s -> en düşük kalan S = %2d / %2d sn (%%%3d)%s%n", name(c), min, s,
                    Math.round(100.0 * min / s), isCritical(min, s) ? "  <-- ÖLÜM TEHLİKESİ ATLATTI" : ""));
        }

        sb.append("\n--- Tavuk Bazında Kovulma / Öğün İstatistikleri ---\n");
        for (Chicken c : chickens) {
            sb.append(String.format("  %-9s | kovulma: %d | tam öğün: %d | kısmi öğün: %d | durum: %s%n",
                    name(c), c.getPreemptedCount(), c.getCompletedMeals(), c.getPartialMeals(),
                    c.getChickenState().getLabel()));
        }
        sb.append(sep).append('\n');

        double[][] copy = new double[saturation.length][];
        int[] deaths = new int[chickens.size()];
        List<ChickenConfig> configs = new ArrayList<>();
        for (int i = 0; i < chickens.size(); i++) {
            copy[i] = saturation[i].clone();
            deaths[i] = chickens.get(i).getDeathSecond();
            configs.add(chickens.get(i).getConfig());
        }
        return new Result(scenario, Collections.unmodifiableList(configs), copy, deaths,
                sb.toString(), totalPreemptions, deadlineMisses);
    }

    // =====================================================================
    //  UI için sorgular
    // =====================================================================

    /** Tüm sistemin tutarlı bir anlık görüntüsü (kısa süreli kilitle alınır). */
    public Status status() {
        lock.lock();
        try {
            List<Chicken.Snapshot> snaps = new ArrayList<>(chickens.size());
            for (Chicken c : chickens) {
                snaps.add(c.snapshot());
            }
            List<Integer> eatingIds = new ArrayList<>();
            for (Chicken c : eating) {
                eatingIds.add(c.getChickenId());
            }
            List<Chicken> ordered = new ArrayList<>(waitQueue);
            ordered.sort(EDF_ORDER);
            List<Integer> queueIds = new ArrayList<>();
            for (Chicken c : ordered) {
                queueIds.add(c.getChickenId());
            }
            return new Status(currentSecond, snaps, eatingIds, queueIds, totalPreemptions,
                    deadlineMisses, started, running, finished);
        } finally {
            lock.unlock();
        }
    }

    /** Son çağrıdan bu yana oluşan olay günlüğü satırlarını döndürür. */
    public List<String> drainEvents() {
        List<String> out = new ArrayList<>();
        String e;
        while ((e = pendingEvents.poll()) != null) {
            out.add(e);
        }
        return out;
    }

    private void log(int tick, String format, Object... args) {
        String line = String.format("[t=%02d] ", tick) + String.format(format, args);
        pendingEvents.add(line);
        System.out.println(line);
    }

    private static String name(Chicken c) {
        return c.getConfig().getName();
    }

    // =====================================================================
    //  Veri taşıyıcıları
    // =====================================================================

    /** Simülasyonun anlık durumu. */
    public record Status(int second, List<Chicken.Snapshot> chickens, List<Integer> eatingIds,
                         List<Integer> queueIds, int totalPreemptions, int deadlineMisses,
                         boolean started, boolean running, boolean finished) {

        public int aliveCount() {
            int n = 0;
            for (Chicken.Snapshot s : chickens) {
                if (s.state() != ChickenState.DEAD) {
                    n++;
                }
            }
            return n;
        }
    }

    /** 90. saniyede üretilen nihai sonuç (grafik + rapor). */
    public record Result(ChickenConfig.Scenario scenario, List<ChickenConfig> configs, double[][] saturation,
                         int[] deathSeconds, String report, int totalPreemptions, int deadlineMisses) {
    }
}
