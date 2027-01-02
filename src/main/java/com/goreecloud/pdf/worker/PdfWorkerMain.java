package com.goreecloud.pdf.worker;

import com.goreecloud.pdf.engine.PdfBoxEngine;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Fixed internal entry point for page operations. Runs only inside {@link Sandbox}. Not a public CLI. */
public final class PdfWorkerMain {
    private PdfWorkerMain() {}
    public static void main(String[] args) {
        var results = Isolation.enter();
        try {
            int most = PdfBoxEngine.MAX_INPUT_BYTES + Frames.overhead(PdfBoxEngine.MAX_MERGE);
            byte[] sent = System.in.readNBytes(most + 1);
            if (sent.length > most) System.exit(Sandbox.EXIT_REJECTED);
            Frames.write(results, work(args, Frames.read(sent, PdfBoxEngine.MAX_MERGE)));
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

    private static List<byte[]> work(String[] args, List<byte[]> inputs) throws IOException {
        if (args.length == 0) throw new IllegalArgumentException("No operation");
        if (args[0].equals("merge")) return List.of(PdfBoxEngine.merge(inputs).bytes());
        if (inputs.size() != 1) throw new IllegalArgumentException("One document expected");
        byte[] input = inputs.get(0);
        return switch (args[0]) {
            case "rotate" -> List.of(PdfBoxEngine.rotate(input, Integer.parseInt(args[1]),
                    Integer.parseInt(args[2])).bytes());
            case "split-every" -> bytes(PdfBoxEngine.splitEvery(input, Integer.parseInt(args[1])));
            case "split" -> {
                var parts = new ArrayList<List<Integer>>();
                for (int i = 1; i < args.length; i++) {
                    var part = new ArrayList<Integer>();
                    for (String page : args[i].split(",")) part.add(Integer.parseInt(page));
                    parts.add(part);
                }
                yield bytes(PdfBoxEngine.split(input, parts));
            }
            default -> throw new IllegalArgumentException("Unknown operation");
        };
    }

    private static List<byte[]> bytes(List<PdfBoxEngine.Derivative> results) {
        return results.stream().map(PdfBoxEngine.Derivative::bytes).toList();
    }
}
