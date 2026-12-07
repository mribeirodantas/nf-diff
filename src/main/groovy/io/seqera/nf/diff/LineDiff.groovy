/*
 * Copyright 2026, Seqera Labs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.seqera.nf.diff

import java.util.function.BiPredicate

import groovy.transform.CompileStatic

/**
 * A minimal line-oriented diff. Produces an ordered list of {@link Op}s
 * (EQUAL / DELETE / INSERT) suitable for rendering a side-by-side view. Kept
 * dependency-free so the renderer stays self-contained.
 *
 * <p>The common prefix and suffix are trimmed first, then the differing middle
 * is diffed with Myers' algorithm, which takes O((n+m)&middot;D) time and
 * O(D&sup2;) memory for D changed lines, instead of an n&times;m table. Output
 * files are usually long and only a little different, so D stays small.
 *
 * <p>When more than {@link #MAX_EDITS} lines differ, a minimal diff would cost
 * too much, so the middle is reported as a whole: every line of A's middle
 * removed, then every line of B's middle added. That is still a correct diff,
 * just not the smallest one, and {@link Result#approximate} says so.
 */
@CompileStatic
class LineDiff {

    static enum Type { EQUAL, DELETE, INSERT }

    /**
     * Most changed lines (deletions plus insertions) a minimal diff is
     * computed for. Bounds memory to about {@code MAX_EDITS}&sup2; ints (16 MB).
     */
    static final int MAX_EDITS = 2000

    @CompileStatic
    static class Op {
        Type type
        String text
        /** Line numbers to show, when the ops are not a whole file (0 = count from 1). */
        int lineA
        int lineB
        Op(Type type, String text) {
            this.type = type
            this.text = text
        }
        Op(Type type, String text, int lineA, int lineB) {
            this(type, text)
            this.lineA = lineA
            this.lineB = lineB
        }
    }

    /** The ops, and whether they are a whole-block replacement rather than a minimal diff. */
    @CompileStatic
    static class Result {
        final List<Op> ops
        /** True when more than {@link #MAX_EDITS} lines differed, so the changed middle is replaced as a block. */
        final boolean approximate
        Result(List<Op> ops, boolean approximate) {
            this.ops = ops
            this.approximate = approximate
        }
    }

    /** Compute the diff turning {@code a} into {@code b}. */
    static List<Op> diff(List<String> a, List<String> b) {
        return diff(a, b, null)
    }

    /**
     * Compute the diff turning {@code a} into {@code b}, treating two lines as
     * equal when {@code same} says so (exact string equality when null). An
     * EQUAL op keeps run A's text.
     */
    static List<Op> diff(List<String> a, List<String> b, BiPredicate<String,String> same) {
        return compute(a, b, same).ops
    }

    /** {@link #diff}, also saying whether the result is approximate. */
    static Result compute(List<String> a, List<String> b, BiPredicate<String,String> same = null, int maxEdits = MAX_EDITS) {
        final eq = same ?: ({ String x, String y -> x == y } as BiPredicate<String,String>)
        final n = a.size()
        final m = b.size()

        // Trim the common prefix and suffix: cheap, and usually most of a file.
        int pre = 0
        while( pre < n && pre < m && eq.test(a.get(pre), b.get(pre)) )
            pre++
        int suf = 0
        while( suf < n - pre && suf < m - pre && eq.test(a.get(n - 1 - suf), b.get(m - 1 - suf)) )
            suf++

        final ops = new ArrayList<Op>(Math.max(n, m) + 16)
        for( int i = 0; i < pre; i++ )
            ops.add(new Op(Type.EQUAL, a.get(i)))

        final middle = myers(a.subList(pre, n - suf), b.subList(pre, m - suf), eq, maxEdits)
        final approximate = middle == null
        if( approximate ) {
            for( int i = pre; i < n - suf; i++ )
                ops.add(new Op(Type.DELETE, a.get(i)))
            for( int j = pre; j < m - suf; j++ )
                ops.add(new Op(Type.INSERT, b.get(j)))
        }
        else
            ops.addAll(middle)

        for( int i = n - suf; i < n; i++ )
            ops.add(new Op(Type.EQUAL, a.get(i)))
        return new Result(ops, approximate)
    }

    /**
     * Myers' greedy shortest-edit-script diff of {@code a} into {@code b}, or
     * {@code null} when it needs more than {@code maxEdits} edits. Deletions
     * come before insertions within a changed block.
     */
    private static List<Op> myers(List<String> a, List<String> b, BiPredicate<String,String> eq, int maxEdits) {
        final n = a.size()
        final m = b.size()
        if( n == 0 || m == 0 ) {
            final out = new ArrayList<Op>(n + m)
            for( String s : a ) out.add(new Op(Type.DELETE, s))
            for( String s : b ) out.add(new Op(Type.INSERT, s))
            return out
        }
        final max = Math.min(n + m, maxEdits)
        final offset = max + 1
        // v[offset + k] = furthest x reached on diagonal k (y = x - k).
        final v = new int[2 * max + 3]
        // trace[d] = v for diagonals -d..d after step d, for the backtrack.
        final trace = new ArrayList<int[]>()
        int found = -1
        for( int d = 0; d <= max && found < 0; d++ ) {
            for( int k = -d; k <= d; k += 2 ) {
                int x
                if( k == -d || (k != d && v[offset + k - 1] < v[offset + k + 1]) )
                    x = v[offset + k + 1]          // down: insert b[y]
                else
                    x = v[offset + k - 1] + 1      // right: delete a[x]
                int y = x - k
                while( x < n && y < m && eq.test(a.get(x), b.get(y)) ) {
                    x++; y++
                }
                v[offset + k] = x
                if( x >= n && y >= m ) {
                    found = d
                    break
                }
            }
            final snap = new int[2 * d + 1]
            System.arraycopy(v, offset - d, snap, 0, 2 * d + 1)
            trace.add(snap)
        }
        if( found < 0 )
            return null

        // Walk back from (n, m), one edit per step, collecting ops in reverse.
        final rev = new ArrayList<Op>(n + m)
        int x = n
        int y = m
        for( int d = found; d > 0; d-- ) {
            final prev = trace.get(d - 1)           // diagonals -(d-1)..(d-1)
            final k = x - y
            final down = k == -d || (k != d && at(prev, d - 1, k - 1) < at(prev, d - 1, k + 1))
            final prevK = down ? k + 1 : k - 1
            final prevX = at(prev, d - 1, prevK)
            final prevY = prevX - prevK
            final startX = down ? prevX : prevX + 1
            final startY = startX - k
            while( x > startX && y > startY ) {
                rev.add(new Op(Type.EQUAL, a.get(x - 1)))
                x--; y--
            }
            if( down )
                rev.add(new Op(Type.INSERT, b.get(prevY)))
            else
                rev.add(new Op(Type.DELETE, a.get(prevX)))
            x = prevX
            y = prevY
        }
        while( x > 0 && y > 0 ) {
            rev.add(new Op(Type.EQUAL, a.get(x - 1)))
            x--; y--
        }
        Collections.reverse(rev)
        return rev
    }

    /** Value for diagonal {@code k} in a snapshot covering {@code -d..d}. */
    private static int at(int[] snap, int d, int k) {
        return snap[k + d]
    }
}
