// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.bootstrap;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** Read-only Anvil region header coverage validator used by bootstrap preflight. */
public final class RegionCoverage {
    private RegionCoverage() {
    }

    public record Result(boolean covered, int checkedChunks, int missingChunks,
            String firstMissing, String message) {
    }

    public static Result verify(Path regionDirectory, int minChunkX, int maxChunkX,
            int minChunkZ, int maxChunkZ) {
        if (regionDirectory == null || !Files.isDirectory(regionDirectory)) {
            return new Result(false, 0, 0, "",
                    "region directory unavailable: " + regionDirectory);
        }
        if (minChunkX > maxChunkX || minChunkZ > maxChunkZ) {
            return new Result(false, 0, 0, "", "invalid chunk coverage bounds");
        }
        Map<Long, byte[]> headers = new HashMap<>();
        int checked = 0;
        int missing = 0;
        String firstMissing = "";
        try {
            for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                    checked++;
                    int rx = Math.floorDiv(cx, 32);
                    int rz = Math.floorDiv(cz, 32);
                    long regionKey = (((long) rx) << 32) ^ (rz & 0xffffffffL);
                    byte[] header = headers.get(regionKey);
                    if (header == null) {
                        Path file = regionDirectory.resolve("r." + rx + "." + rz + ".mca");
                        if (!Files.isRegularFile(file)) {
                            header = new byte[0];
                        } else {
                            byte[] raw = new byte[4096];
                            try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "r")) {
                                int read = raf.read(raw);
                                if (read < 4096) header = new byte[0];
                                else header = raw;
                            }
                        }
                        headers.put(regionKey, header);
                    }
                    int localX = Math.floorMod(cx, 32);
                    int localZ = Math.floorMod(cz, 32);
                    boolean present = false;
                    if (header.length == 4096) {
                        int entry = (localX + localZ * 32) * 4;
                        int loc = ((header[entry] & 0xFF) << 24) | ((header[entry + 1] & 0xFF) << 16)
                                | ((header[entry + 2] & 0xFF) << 8) | (header[entry + 3] & 0xFF);
                        present = loc != 0;
                    }
                    if (!present) {
                        missing++;
                        if (firstMissing.isEmpty()) firstMissing = cx + "," + cz;
                    }
                }
            }
        } catch (IOException e) {
            return new Result(false, checked, missing, firstMissing,
                    "region coverage read failed: " + e.getMessage());
        }
        if (missing > 0) {
            return new Result(false, checked, missing, firstMissing,
                    "pre-generated region coverage incomplete: missing=" + missing + "/" + checked
                            + " firstMissingChunk=" + firstMissing
                            + " boundsChunks=[" + minChunkX + ".." + maxChunkX + "," + minChunkZ + ".." + maxChunkZ
                            + "]; bootstrap refuses to generate terrain");
        }
        return new Result(true, checked, 0, "",
                "pre-generated coverage verified chunks=" + checked);
    }
}
