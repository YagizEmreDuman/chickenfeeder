package model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Bir tavuğun değişmez (immutable) zamanlama parametreleri.
 * <ul>
 *   <li><b>C</b> – Tam doyma süresi (sn)</li>
 *   <li><b>T</b> – Tam tok kalma süresi (sn)</li>
 *   <li><b>S</b> – Açlığa dayanma süresi / göreli deadline (sn)</li>
 * </ul>
 */
public final class ChickenConfig {

    /** Standart veri seti: her satır {C, T, S}. Satır indeksi tavuk numarasıdır. */
    private static final int[][] STANDARD_DATA = {
            {15, 20, 25}, // Tavuk 0
            {4, 15, 6},   // Tavuk 1
            {12, 25, 22}, // Tavuk 2
            {5, 12, 7},   // Tavuk 3
            {15, 30, 28}, // Tavuk 4
            {6, 18, 8},   // Tavuk 5
            {10, 22, 15}, // Tavuk 6
            {3, 10, 4},   // Tavuk 7
            {14, 28, 24}, // Tavuk 8
            {7, 19, 10}   // Tavuk 9
    };

    /** Aşırı yük / stres veri seti (TC-03, toplam kullanım oranı U ≈ 4.45 > 3.0): {C, T, S}. */
    private static final int[][] OVERLOAD_DATA = {
            {15, 12, 8},  // Tavuk 0
            {6, 10, 5},   // Tavuk 1
            {14, 14, 9},  // Tavuk 2
            {7, 9, 5},    // Tavuk 3
            {15, 18, 14}, // Tavuk 4
            {8, 11, 6},   // Tavuk 5
            {12, 15, 10}, // Tavuk 6
            {5, 8, 4},    // Tavuk 7
            {14, 16, 10}, // Tavuk 8
            {9, 13, 7}    // Tavuk 9
    };

    private final int id;
    private final int eatTime;     // C
    private final int fullTime;    // T
    private final int starveTime;  // S

    public ChickenConfig(int id, int eatTime, int fullTime, int starveTime) {
        if (eatTime <= 0 || fullTime <= 0 || starveTime <= 0) {
            throw new IllegalArgumentException("C, T ve S pozitif olmalıdır (Tavuk " + id + ")");
        }
        this.id = id;
        this.eatTime = eatTime;
        this.fullTime = fullTime;
        this.starveTime = starveTime;
    }

    public int getId() {
        return id;
    }

    public String getName() {
        return "Tavuk " + id;
    }

    /** C: tam doyma süresi (sn). */
    public int getEatTime() {
        return eatTime;
    }

    /** T: tam tok kalma süresi (sn). */
    public int getFullTime() {
        return fullTime;
    }

    /** S: açlığa dayanma süresi / göreli deadline (sn). */
    public int getStarveTime() {
        return starveTime;
    }

    /** Yalnızca S değeri farklı olan yeni bir yapılandırma döndürür. */
    public ChickenConfig withStarveTime(int newStarveTime) {
        return new ChickenConfig(id, eatTime, fullTime, newStarveTime);
    }

    @Override
    public String toString() {
        return String.format("%s (C=%d, T=%d, S=%d)", getName(), eatTime, fullTime, starveTime);
    }

    /** Senaryo 3 (TC-03) aşırı yük / stres veri setini döndürür (U ≈ 4.45 > 3.0). */
    public static List<ChickenConfig> getOverloadDataset() {
        List<ChickenConfig> list = new ArrayList<>(OVERLOAD_DATA.length);
        for (int i = 0; i < OVERLOAD_DATA.length; i++) {
            int[] row = OVERLOAD_DATA[i];
            list.add(new ChickenConfig(i, row[0], row[1], row[2]));
        }
        return Collections.unmodifiableList(list);
    }

    /** Kullanıcının simülasyon öncesinde seçebileceği veri setleri. */
    public enum Scenario {

        STANDARD("Senaryo 1 - Standart Veri Seti"),
        CHALLENGING("Senaryo 2 - Zorlayıcı Veri Seti (S Değiştirilmiş)"),
        OVERLOAD("Senaryo 3 - Aşırı Yük / Stres Veri Seti (U > 3)");

        private final String title;

        Scenario(String title) {
            this.title = title;
        }

        public String getTitle() {
            return title;
        }

        /** Senaryoya ait 10 tavuğun parametrelerini üretir. */
        public List<ChickenConfig> createConfigs() {
            if (this == OVERLOAD) {
                return getOverloadDataset();
            }
            List<ChickenConfig> list = new ArrayList<>();
            for (int i = 0; i < STANDARD_DATA.length; i++) {
                int[] row = STANDARD_DATA[i];
                list.add(new ChickenConfig(i, row[0], row[1], row[2]));
            }
            if (this == CHALLENGING) {
                // Zorlayıcı set: yalnızca Tavuk 0, 2 ve 8'in S değerleri düşürülür.
                list.set(0, list.get(0).withStarveTime(10));
                list.set(2, list.get(2).withStarveTime(11));
                list.set(8, list.get(8).withStarveTime(12));
            }
            return Collections.unmodifiableList(list);
        }

        @Override
        public String toString() {
            return title;
        }
    }
}
