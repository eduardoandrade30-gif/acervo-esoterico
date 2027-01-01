package com.splendor.acervoesoterico;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

// Gerador de QR Code compacto (modo byte, correção M, versões 1 a 10),
// sem biblioteca externa e sem internet. Algoritmo padrão ISO/IEC 18004:
// fluxo de bits, Reed-Solomon sobre GF(256), entrelaçamento de blocos,
// módulos de função, máscaras avaliadas por penalidade e bits de formato.
final class QrCode {
    private static final int[] ECC_PER_BLOCK_M = {
        -1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26
    };
    private static final int[] NUM_BLOCKS_M = {
        -1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5
    };
    private static final int[][] ALIGNMENT = {
        {}, {}, {6, 18}, {6, 22}, {6, 26}, {6, 30}, {6, 34},
        {6, 22, 38}, {6, 24, 42}, {6, 26, 46}, {6, 28, 50}
    };

    final int size;
    private final boolean[][] modules;
    private final boolean[][] function;

    private QrCode(int version) {
        size = version * 4 + 17;
        modules = new boolean[size][size];
        function = new boolean[size][size];
    }

    boolean get(int x, int y) { return modules[y][x]; }

    static QrCode encode(String text) {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        int version = -1;
        for (int v = 1; v <= 10; v++) {
            int capBits = getNumDataCodewords(v) * 8;
            int used = 4 + (v <= 9 ? 8 : 16) + data.length * 8;
            if (used <= capBits) { version = v; break; }
        }
        if (version < 0) throw new IllegalArgumentException("texto longo demais para o QR");
        byte[] dataCodewords = makeDataCodewords(data, version);
        byte[] all = addEccAndInterleave(dataCodewords, version);
        QrCode best = null;
        int bestPenalty = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            QrCode qr = new QrCode(version);
            qr.drawFunctionPatterns();
            qr.drawCodewords(all);
            qr.applyMask(mask);
            qr.drawFormatBits(mask);
            int penalty = qr.getPenaltyScore();
            if (penalty < bestPenalty) { bestPenalty = penalty; best = qr; }
        }
        return best;
    }

    private static int getNumRawDataModules(int ver) {
        int result = (16 * ver + 128) * ver + 64;
        if (ver >= 2) {
            int numAlign = ver / 7 + 2;
            result -= (25 * numAlign - 10) * numAlign - 55;
            if (ver >= 7) result -= 36;
        }
        return result;
    }

    private static int getNumDataCodewords(int ver) {
        return getNumRawDataModules(ver) / 8
                - ECC_PER_BLOCK_M[ver] * NUM_BLOCKS_M[ver];
    }

    private static byte[] makeDataCodewords(byte[] data, int ver) {
        int capBits = getNumDataCodewords(ver) * 8;
        List<Boolean> bits = new ArrayList<>();
        appendBits(bits, 0x4, 4); // modo byte
        appendBits(bits, data.length, ver <= 9 ? 8 : 16);
        for (byte b : data) appendBits(bits, b & 0xFF, 8);
        appendBits(bits, 0, Math.min(4, capBits - bits.size()));
        appendBits(bits, 0, (8 - bits.size() % 8) % 8);
        for (int pad = 0xEC; bits.size() < capBits; pad ^= 0xEC ^ 0x11)
            appendBits(bits, pad, 8);
        byte[] out = new byte[bits.size() / 8];
        for (int i = 0; i < bits.size(); i++)
            if (bits.get(i)) out[i >>> 3] |= (byte) (1 << (7 - (i & 7)));
        return out;
    }

    private static void appendBits(List<Boolean> bits, int val, int len) {
        for (int i = len - 1; i >= 0; i--) bits.add(((val >>> i) & 1) != 0);
    }

    private static byte[] addEccAndInterleave(byte[] data, int ver) {
        int numBlocks = NUM_BLOCKS_M[ver];
        int eccLen = ECC_PER_BLOCK_M[ver];
        int rawCodewords = getNumRawDataModules(ver) / 8;
        int numShortBlocks = numBlocks - rawCodewords % numBlocks;
        int shortBlockLen = rawCodewords / numBlocks;
        byte[][] blocks = new byte[numBlocks][];
        byte[] divisor = reedSolomonDivisor(eccLen);
        int k = 0;
        for (int i = 0; i < numBlocks; i++) {
            int datLen = shortBlockLen - eccLen + (i < numShortBlocks ? 0 : 1);
            byte[] block = new byte[shortBlockLen + 1];
            System.arraycopy(data, k, block, 0, datLen);
            k += datLen;
            byte[] ecc = reedSolomonRemainder(block, datLen, divisor);
            System.arraycopy(ecc, 0, block, block.length - eccLen, eccLen);
            blocks[i] = block;
        }
        byte[] result = new byte[rawCodewords];
        int p = 0;
        for (int i = 0; i < blocks[0].length; i++) {
            for (int j = 0; j < numBlocks; j++) {
                if (i != shortBlockLen - eccLen || j >= numShortBlocks)
                    result[p++] = blocks[j][i];
            }
        }
        return result;
    }

    private static byte[] reedSolomonDivisor(int degree) {
        byte[] result = new byte[degree];
        result[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < result.length; j++) {
                result[j] = (byte) reedSolomonMultiply(result[j] & 0xFF, root);
                if (j + 1 < result.length) result[j] ^= result[j + 1];
            }
            root = reedSolomonMultiply(root, 0x02);
        }
        return result;
    }

    private static byte[] reedSolomonRemainder(byte[] data, int dataLen, byte[] divisor) {
        byte[] result = new byte[divisor.length];
        for (int i = 0; i < dataLen; i++) {
            int factor = (data[i] ^ result[0]) & 0xFF;
            System.arraycopy(result, 1, result, 0, result.length - 1);
            result[result.length - 1] = 0;
            for (int j = 0; j < result.length; j++)
                result[j] ^= (byte) reedSolomonMultiply(divisor[j] & 0xFF, factor);
        }
        return result;
    }

    private static int reedSolomonMultiply(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            if (((y >>> i) & 1) != 0) z ^= x;
        }
        return z;
    }

    private void setFunction(int x, int y, boolean dark) {
        if (0 <= x && x < size && 0 <= y && y < size) {
            modules[y][x] = dark;
            function[y][x] = true;
        }
    }

    private void drawFunctionPatterns() {
        for (int i = 0; i < size; i++) {
            setFunction(6, i, i % 2 == 0);
            setFunction(i, 6, i % 2 == 0);
        }
        drawFinder(3, 3);
        drawFinder(size - 4, 3);
        drawFinder(3, size - 4);
        int[] align = ALIGNMENT[(size - 17) / 4];
        for (int i = 0; i < align.length; i++) {
            for (int j = 0; j < align.length; j++) {
                if (!((i == 0 && j == 0) || (i == 0 && j == align.length - 1)
                        || (i == align.length - 1 && j == 0)))
                    drawAlignment(align[j], align[i]);
            }
        }
        drawFormatBits(0); // reserva, valor final depois da máscara
        int ver = (size - 17) / 4;
        if (ver >= 7) {
            int rem = ver;
            for (int i = 0; i < 12; i++) rem = (rem << 1) ^ ((rem >>> 11) * 0x1F25);
            int bits = ver << 12 | rem;
            for (int i = 0; i < 18; i++) {
                boolean bit = ((bits >>> i) & 1) != 0;
                setFunction(size - 11 + i % 3, i / 3, bit);
                setFunction(i / 3, size - 11 + i % 3, bit);
            }
        }
    }

    private void drawFinder(int x, int y) {
        for (int dy = -4; dy <= 4; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                setFunction(x + dx, y + dy, dist != 2 && dist != 4);
            }
        }
    }

    private void drawAlignment(int x, int y) {
        for (int dy = -2; dy <= 2; dy++)
            for (int dx = -2; dx <= 2; dx++)
                setFunction(x + dx, y + dy, Math.max(Math.abs(dx), Math.abs(dy)) != 1);
    }

    private void drawFormatBits(int mask) {
        int data = 0 /* M = 00 */ << 3 | mask;
        int rem = data;
        for (int i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        int bits = (data << 10 | rem) ^ 0x5412;
        for (int i = 0; i <= 5; i++) setFunction(8, i, getBit(bits, i));
        setFunction(8, 7, getBit(bits, 6));
        setFunction(8, 8, getBit(bits, 7));
        setFunction(7, 8, getBit(bits, 8));
        for (int i = 9; i < 15; i++) setFunction(14 - i, 8, getBit(bits, i));
        for (int i = 0; i < 8; i++) setFunction(size - 1 - i, 8, getBit(bits, i));
        for (int i = 8; i < 15; i++) setFunction(8, size - 15 + i, getBit(bits, i));
        setFunction(8, size - 8, true);
    }

    private static boolean getBit(int x, int i) { return ((x >>> i) & 1) != 0; }

    private void drawCodewords(byte[] data) {
        int i = 0;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int vert = 0; vert < size; vert++) {
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    boolean upward = ((right + 1) & 2) == 0;
                    int y = upward ? size - 1 - vert : vert;
                    if (!function[y][x] && i < data.length * 8) {
                        modules[y][x] = getBit(data[i >>> 3] & 0xFF, 7 - (i & 7));
                        i++;
                    }
                }
            }
        }
    }

    private void applyMask(int mask) {
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                boolean invert;
                switch (mask) {
                    case 0: invert = (x + y) % 2 == 0; break;
                    case 1: invert = y % 2 == 0; break;
                    case 2: invert = x % 3 == 0; break;
                    case 3: invert = (x + y) % 3 == 0; break;
                    case 4: invert = (x / 3 + y / 2) % 2 == 0; break;
                    case 5: invert = (x * y) % 2 + (x * y) % 3 == 0; break;
                    case 6: invert = ((x * y) % 2 + (x * y) % 3) % 2 == 0; break;
                    case 7: invert = ((x + y) % 2 + (x * y) % 3) % 2 == 0; break;
                    default: throw new IllegalArgumentException();
                }
                if (invert && !function[y][x]) modules[y][x] ^= true;
            }
        }
    }

    private int getPenaltyScore() {
        int result = 0;
        int runColor = 0, runX = 0, runY = 0;
        int[] runHistory = new int[7];
        for (int y = 0; y < size; y++) {
            runColor = 0; runX = 0; runHistory = new int[7];
            for (int x = 0; x < size; x++) {
                if (modules[y][x] == (runColor == 1)) {
                    runX++;
                    if (runX == 5) result += 3;
                    else if (runX > 5) result++;
                } else {
                    finderPenaltyAddHistory(runX, runHistory);
                    if (runColor == 0) result += finderPenaltyCountPatterns(runHistory) * 40;
                    runColor = modules[y][x] ? 1 : 0;
                    runX = 1;
                }
            }
            result += finderPenaltyTerminateAndCount(runColor == 1, runX, runHistory) * 40;
        }
        for (int x = 0; x < size; x++) {
            runColor = 0; runY = 0; runHistory = new int[7];
            for (int y = 0; y < size; y++) {
                if (modules[y][x] == (runColor == 1)) {
                    runY++;
                    if (runY == 5) result += 3;
                    else if (runY > 5) result++;
                } else {
                    finderPenaltyAddHistory(runY, runHistory);
                    if (runColor == 0) result += finderPenaltyCountPatterns(runHistory) * 40;
                    runColor = modules[y][x] ? 1 : 0;
                    runY = 1;
                }
            }
            result += finderPenaltyTerminateAndCount(runColor == 1, runY, runHistory) * 40;
        }
        for (int y = 0; y < size - 1; y++) {
            for (int x = 0; x < size - 1; x++) {
                boolean c = modules[y][x];
                if (c == modules[y][x + 1] && c == modules[y + 1][x] && c == modules[y + 1][x + 1])
                    result += 3;
            }
        }
        int dark = 0;
        for (boolean[] row : modules) for (boolean c : row) if (c) dark++;
        int total = size * size;
        int k = (int) (Math.abs(dark * 20L - total * 10L) + total - 1) / total - 1;
        result += Math.max(0, k) * 10;
        return result;
    }

    private void finderPenaltyAddHistory(int run, int[] history) {
        if (history[0] == 0) run += size;
        System.arraycopy(history, 0, history, 1, history.length - 1);
        history[0] = run;
    }

    private int finderPenaltyCountPatterns(int[] history) {
        int n = history[1];
        boolean core = n > 0 && history[2] == n && history[3] == n * 3
                && history[4] == n && history[5] == n;
        return (core && history[0] >= n * 4 && history[6] >= n ? 1 : 0)
                + (core && history[6] >= n * 4 && history[0] >= n ? 1 : 0);
    }

    private int finderPenaltyTerminateAndCount(boolean currentRunColor, int run, int[] history) {
        if (currentRunColor) {
            finderPenaltyAddHistory(run, history);
            run = 0;
        }
        run += size;
        finderPenaltyAddHistory(run, history);
        return finderPenaltyCountPatterns(history);
    }
}
