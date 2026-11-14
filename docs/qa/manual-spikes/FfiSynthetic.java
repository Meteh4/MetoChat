// Owner-run manual JNA spike, not production integration.
import com.sun.jna.Library;
import com.sun.jna.Native;

public class FfiSynthetic {
    public interface Probe extends Library {
        int synthetic_key_boundary();
        int synthetic_caught_panic();
    }
    public static void main(String[] args) {
        Probe probe = Native.load(args[0], Probe.class);
        int keyResult = probe.synthetic_key_boundary();
        int panicResult = probe.synthetic_caught_panic();
        System.out.println("JNA version: " + Native.VERSION);
        System.out.println("Synthetic key status: " + keyResult);
        System.out.println("Caught panic status: " + panicResult);
        System.out.println("JVM continued after synthetic panic");
        if (keyResult != 1 || panicResult != -1) {
            throw new IllegalStateException("Unexpected spike result");
        }
    }
}
