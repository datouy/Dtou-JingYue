
package com.dtou.nonroot;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Domain suffix matcher. A listed domain blocks itself and all of its subdomains.
 *
 * <p>Open-addressed 64-bit hash table with exact string verification on hash hits.
 * Zero allocations on the ASCII hot path; large rule sets get a 256KB Bloom prefilter.
 */
public final class DomainFilter {

    private static final long B31 = 31L;
    private static final long[] POW31 = new long[256];
    static {
        long p = 1;
        for (int i = 0; i < POW31.length; i++) {
            POW31[i] = p;
            p *= B31;
        }
    }

    private final long[] keys;
    private final String[] values;
    private final int[] meta;
    private final int size;
    private final long[] bloom;
    private final int bloomMask;

    private DomainFilter(long[] keys, String[] values, int[] meta, int size,
                         long[] bloom, int bloomMask) {
        this.keys = keys;
        this.values = values;
        this.meta = meta;
        this.size = size;
        this.bloom = bloom;
        this.bloomMask = bloomMask;
    }

    public static DomainFilter fromLines(Iterable<String> lines) {
        Map<String, Integer> dedup = new HashMap<>();
        for (String raw : lines) {
            String domain = normalizeRule(raw);
            if (domain != null) dedup.put(domain, Integer.valueOf(1));
        }
        return fromMetaMap(dedup, dedup.size());
    }

    public static DomainFilter fromMetaMap(Map<String, Integer> values, int reportedSize) {
        Map<String, Integer> normalized = new HashMap<>(values.size() * 2);
        for (Map.Entry<String, Integer> en : values.entrySet()) {
            String k = en.getKey();
            if (k == null || k.isEmpty()) continue;
            int v = en.getValue() | (1 << 30);
            normalized.put(k.toLowerCase(Locale.ROOT), Integer.valueOf(v));
        }
        int cap = 16;
        while (cap < normalized.size() * 2) cap <<= 1;
        long[] keys = new long[cap];
        String[] vals = new String[cap];
        int[] metas = new int[cap];
        int mask = cap - 1;
        for (Map.Entry<String, Integer> en : normalized.entrySet()) {
            String k = en.getKey();
            long h = hashStringLower(k);
            if (h == 0) h = 1;
            int i = spread(h) & mask;
            while (keys[i] != 0) {
                if (vals[i].equals(k)) break;
                i = (i + 1) & mask;
            }
            keys[i] = h;
            vals[i] = k;
            metas[i] = en.getValue();
        }
        long[] bloom = null;
        int bloomMask = 0;
        if (reportedSize >= 64) {
            int shift = 16;
            while (shift < 22 && (1L << shift) < (long) reportedSize * 256) shift++;
            bloomMask = (1 << shift) - 1;
            bloom = new long[1 << (shift - 6)];
            // Insert each rule's entire suffix chain so Bloom prefilter has zero false negatives
            // even when only a parent suffix is listed.
            for (String k : normalized.keySet()) {
                for (int s = 0; s < k.length(); s++) {
                    boolean boundary = (s == 0) || (k.charAt(s - 1) == '.');
                    if (!boundary) continue;
                    // Only include non-trailing-dot suffixes that original loop visits
                    if (s == k.length() - 1) continue;
                    int b = bloomHashRange(k, s, k.length()) & bloomMask;
                    bloom[b >>> 6] |= 1L << (b & 63);
                }
                int b0 = bloomHash(k) & bloomMask;
                bloom[b0 >>> 6] |= 1L << (b0 & 63);
            }
        }
        return new DomainFilter(keys, vals, metas, reportedSize, bloom, bloomMask);
    }

    private static int spread(long h) {
        int x = (int) h;
        return (x ^ (x >>> 16)) & 0x7fffffff;
    }

    private static long hashStringLower(String s) {
        long h = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 'A' && c <= 'Z') c = (char) (c + 32);
            h = h * B31 + c;
        }
        return h != 0 ? h : 1L;
    }

    private static int bloomHash(String s) {
        return bloomHashRange(s, 0, s.length());
    }

    private static int bloomHashRange(CharSequence s, int start, int end) {
        int h = 0x811c9dc5;
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            if (c >= 'A' && c <= 'Z') c = (char) (c + 32);
            h = (h ^ c) * 0x01000193;
        }
        h ^= h >>> 16;
        h *= 0x85ebca6b;
        h ^= h >>> 13;
        return h & 0x7fffffff;
    }

    private static char lowerAscii(char c) {
        return (c >= 'A' && c <= 'Z') ? (char) (c + 32) : c;
    }

    private static String normalizeRule(String raw) {
        if (raw == null) return null;
        String line = raw.trim();
        if (line.isEmpty() || line.startsWith("#")) return null;
        if (line.startsWith("||")) line = line.substring(2);
        if (line.endsWith("^")) line = line.substring(0, line.length() - 1);
        line = line.toLowerCase(Locale.ROOT);
        while (line.endsWith(".")) line = line.substring(0, line.length() - 1);
        return (!line.isEmpty() && line.indexOf('.') >= 0) ? line : null;
    }

    public int size() {
        return size;
    }

    public int findSuffixMeta(CharSequence cs, int start, int end) {
        if (start >= end) return 0;
        long h = 0;
        for (int i = start; i < end; i++) {
            char c = cs.charAt(i);
            if (c >= 128) {
                return findExactLower(cs.subSequence(start, end).toString().toLowerCase(Locale.ROOT));
            }
            h = h * B31 + (c >= 'A' && c <= 'Z' ? (c + 32) : c);
        }
        return lookupHashed(cs, start, end, h != 0 ? h : 1);
    }

    private int findExactLower(String s) {
        long h = hashStringLower(s);
        if (h == 0) h = 1;
        int mask = keys.length - 1;
        int i = spread(h) & mask;
        while (true) {
            long k = keys[i];
            if (k == 0) return 0;
            if (k == h && values[i].equals(s)) return meta[i];
            i = (i + 1) & mask;
        }
    }

    private int lookupHashed(CharSequence cs, int start, int end, long h) {
        long[] keys = this.keys;
        String[] values = this.values;
        int mask = keys.length - 1;
        int i = spread(h) & mask;
        int len = end - start;
        while (true) {
            long k = keys[i];
            if (k == 0) return 0;
            if (k == h) {
                String v = values[i];
                if (v.length() == len) {
                    boolean eq = true;
                    for (int j = 0; j < len; j++) {
                        if (v.charAt(j) != lowerAscii(cs.charAt(start + j))) { eq = false; break; }
                    }
                    if (eq) return meta[i];
                }
            }
            i = (i + 1) & mask;
        }
    }

    /**
     * Returns OR of metadata across the original label suffix chain:
     * while(true) { check(cur); dot = indexOf('.', cur); if (dot < 0 || dot == end-1) break; cur = dot+1; }
     */
    /**
     * Same as {@link #findMetaOrSuffixChain(CharSequence, int, int)} but stops scanning as soon as
     * a metadata value with non-zero high-tag bits (bits 8..15) or bit 0 (priority-stop marker) is found.
     * Used by AdBlockRules where business roots and whitelists short-circuit all lower-priority rules.
     */
    public int findMetaOrSuffixChainShortCircuit(CharSequence cs, int start, int end, int stopBitsMask) {
        if (start >= end) return 0;
        long h = 0;
        long w = 1;
        int result = 0;
        for (int i = end - 1; i >= start; i--) {
            char c = cs.charAt(i);
            if (c >= 128) return findMetaOrSuffixChainSlow(cs, start, end);
            if (c == '.' && i + 1 < end) {
                // h holds exact polynomial hash of cs[i+1..end) (and w == 31^(end-i-1))
                int meta = lookupHashed(cs, i + 1, end, h != 0 ? h : 1L);
                result |= meta;
                if ((meta & stopBitsMask) != 0) return result;
            }
            h += (c >= 'A' && c <= 'Z' ? (c + 32) : c) * w;
            w *= B31;
        }
        int meta = lookupHashed(cs, start, end, h != 0 ? h : 1L);
        return result | meta;
    }

    /** Returns metadata stored for the full range only (not its parent suffixes). */
    public int findExactMeta(CharSequence cs, int start, int end) {
        if (start >= end) return 0;
        long h = 0;
        long w = 1;
        for (int i = end - 1; i >= start; i--) {
            char c = cs.charAt(i);
            if (c >= 128) {
                return findExactLower(
                        cs.subSequence(start, end).toString().toLowerCase(Locale.ROOT));
            }
            h += (c >= 'A' && c <= 'Z' ? (c + 32) : c) * w;
            w *= B31;
        }
        return lookupHashed(cs, start, end, h != 0 ? h : 1L);
    }

    public int findMetaOrSuffixChain(CharSequence cs, int start, int end) {
        if (start >= end) return 0;
        long h = 0;
        long w = 1;
        int result = 0;
        for (int i = end - 1; i >= start; i--) {
            char c = cs.charAt(i);
            if (c >= 128) return findMetaOrSuffixChainSlow(cs, start, end);
            if (c == '.' && i + 1 < end) {
                result |= lookupHashed(cs, i + 1, end, h != 0 ? h : 1L);
            }
            h += (c >= 'A' && c <= 'Z' ? (c + 32) : c) * w;
            w *= B31;
        }
        return result | lookupHashed(cs, start, end, h != 0 ? h : 1L);
    }

    private int findMetaOrSuffixChainSlow(CharSequence cs, int start, int end) {
        String name = cs.subSequence(start, end).toString().toLowerCase(Locale.ROOT);
        while (name.endsWith(".")) name = name.substring(0, name.length() - 1);
        int result = 0;
        while (!name.isEmpty()) {
            result |= findExactLower(name);
            int dot = name.indexOf('.');
            if (dot < 0 || dot == name.length() - 1) break;
            name = name.substring(dot + 1);
        }
        return result;
    }

    public boolean isBlocked(String host) {
        if (host == null) return false;
        int start = 0;
        int end = host.length();
        while (start < end && host.charAt(start) <= ' ') start++;
        while (end > start && host.charAt(end - 1) <= ' ') end--;
        while (end > start && host.charAt(end - 1) == '.') end--;
        if (start >= end) return false;
        return isBlockedAsciiRange(host, start, end);
    }

    public boolean isBlockedAsciiRange(CharSequence cs, int start, int end) {
        return findMetaOrSuffixChain(cs, start, end) != 0;
    }

    /** Bloom-prefiltered range lookup (caller already stripped trailing dots/trimmed). */
    public boolean isBlockedFastRange(CharSequence cs, int start, int end) {
        if (bloom != null && start < end && !bloomMightHit(cs, start, end)) return false;
        return isBlockedAsciiRange(cs, start, end);
    }

    private boolean bloomMightHit(CharSequence cs, int start, int end) {
        int cur = start;
        while (cur < end) {
            int h = 0x811c9dc5;
            int dot = -1;
            for (int i = cur; i < end; i++) {
                char c = cs.charAt(i);
                if (c >= 127 || c < 32) return true;
                if (c >= 'A' && c <= 'Z') c = (char) (c + 32);
                h = (h ^ c) * 0x01000193;
                if (c == '.' && dot < 0) dot = i;
            }
            h ^= h >>> 16;
            h *= 0x85ebca6b;
            h ^= h >>> 13;
            h &= 0x7fffffff;
            int b = h & bloomMask;
            if ((bloom[b >>> 6] & (1L << (b & 63))) != 0) return true;
            if (dot < 0 || dot == end - 1) return false;
            cur = dot + 1;
        }
        return false;
    }

    public boolean isBlockedRange(CharSequence cs, int start, int end) {
        while (start < end && cs.charAt(start) <= ' ') start++;
        while (end > start && (cs.charAt(end - 1) <= ' ' || cs.charAt(end - 1) == '.')) end--;
        return isBlockedAsciiRange(cs, start, end);
    }

    public boolean matchesNormalizedSuffix(String host) {
        if (host == null) return false;
        return isBlockedAsciiRange(host, 0, host.length());
    }
}
