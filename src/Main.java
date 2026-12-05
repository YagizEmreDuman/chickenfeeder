import model.ChickenConfig;
import monitor.FeederMonitor;
import ui.SimulationFrame;

import javax.swing.SwingUtilities;
import javax.swing.ToolTipManager;
import java.util.concurrent.CountDownLatch;

/**
 * Kesintili (Preemptive) EDF Çizelgelemeli Tavuk Çiftliği Simülasyonu - giriş noktası.
 * <p>
 * Kullanım:
 * <pre>
 *   java -cp bin Main                 → Grafik arayüz (varsayılan)
 *   java -cp bin Main --console 1     → Arayüzsüz çalıştırma, Senaryo 1 (Standart)
 *   java -cp bin Main --console 2     → Arayüzsüz çalıştırma, Senaryo 2 (Zorlayıcı)
 *   java -cp bin Main --console 3     → Arayüzsüz çalıştırma, Senaryo 3 (Aşırı Yük / Stres)
 * </pre>
 */
public class Main {

    public static void main(String[] args) throws InterruptedException {
        if (args.length > 0 && args[0].equalsIgnoreCase("--console")) {
            ChickenConfig.Scenario scenario = ChickenConfig.Scenario.STANDARD;
            if (args.length > 1) {
                scenario = switch (args[1]) {
                    case "2" -> ChickenConfig.Scenario.CHALLENGING;
                    case "3" -> ChickenConfig.Scenario.OVERLOAD;
                    default -> ChickenConfig.Scenario.STANDARD;
                };
            }
            runConsole(scenario);
            return;
        }
        System.setProperty("awt.useSystemAAFontSettings", "on");
        SwingUtilities.invokeLater(() -> {
            ToolTipManager.sharedInstance().setInitialDelay(300);
            new SimulationFrame().setVisible(true);
        });
    }

    /** Arayüz olmadan simülasyonu çalıştırır; olaylar ve rapor konsola yazılır. */
    private static void runConsole(ChickenConfig.Scenario scenario) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        FeederMonitor monitor = new FeederMonitor(scenario);
        monitor.setFinishListener(result -> done.countDown());
        monitor.start();
        done.await();
    }
}
