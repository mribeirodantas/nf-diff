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
 * A minimal line-oriented diff based on the classic longest-common-subsequence
 * algorithm. Produces an ordered list of {@link Op}s (EQUAL / DELETE / INSERT)
 * suitable for rendering a side-by-side view. Kept dependency-free so the
 * renderer stays self-contained.
 */
@CompileStatic
class LineDiff {

    static enum Type { EQUAL, DELETE, INSERT }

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
        final eq = same ?: ({ String x, String y -> x == y } as BiPredicate<String,String>)
        final n = a.size()
        final m = b.size()

        // LCS length table
        final dp = new int[n + 1][m + 1]
        for( int i = n - 1; i >= 0; i-- ) {
            for( int j = m - 1; j >= 0; j-- ) {
                if( eq.test(a.get(i), b.get(j)) )
                    dp[i][j] = dp[i + 1][j + 1] + 1
                else
                    dp[i][j] = Math.max(dp[i + 1][j], dp[i][j + 1])
            }
        }

        // backtrack into an ordered op list
        final ops = new ArrayList<Op>()
        int i = 0
        int j = 0
        while( i < n && j < m ) {
            if( eq.test(a.get(i), b.get(j)) ) {
                ops.add(new Op(Type.EQUAL, a.get(i)))
                i++; j++
            }
            else if( dp[i + 1][j] >= dp[i][j + 1] ) {
                ops.add(new Op(Type.DELETE, a.get(i)))
                i++
            }
            else {
                ops.add(new Op(Type.INSERT, b.get(j)))
                j++
            }
        }
        while( i < n ) {
            ops.add(new Op(Type.DELETE, a.get(i)))
            i++
        }
        while( j < m ) {
            ops.add(new Op(Type.INSERT, b.get(j)))
            j++
        }
        return ops
    }
}
