package com.goreecloud.pdf.worker;

import com.goreecloud.pdf.engine.PdfBoxEngine;
import java.io.IOException;

/** Fixed internal entry point for rotation. Runs only inside {@link Sandbox}. Not a public CLI. */
public final class PdfWorkerMain {
    private PdfWorkerMain() {}
    public static void main(String[] args) {
        var results = Isolation.enter();
        if (args.length != 2) System.exit(Sandbox.EXIT_REJECTED);
        try {
            int page = Integer.parseInt(args[0]), degrees = Integer.parseInt(args[1]);
            byte[] input = System.in.readNBytes(PdfBoxEngine.MAX_INPUT_BYTES + 1);
            results.write(PdfBoxEngine.rotate(input, page, degrees).bytes());
            results.flush();
            if (results.checkError()) System.exit(Sandbox.EXIT_FAILED);
        } catch (IllegalArgumentException | IOException e) {
            System.exit(Sandbox.EXIT_REJECTED);
        } catch (StackOverflowError e) {
            System.exit(Sandbox.EXIT_RESOURCE);
        } catch (RuntimeException | LinkageError e) {
            System.exit(Sandbox.EXIT_FAILED);
        }
    }
}
