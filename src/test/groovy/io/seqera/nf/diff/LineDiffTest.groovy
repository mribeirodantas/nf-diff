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

import spock.lang.Specification

class LineDiffTest extends Specification {

    def 'identical input yields only EQUAL ops'() {
        given:
        def a = ['one', 'two', 'three']

        when:
        def ops = LineDiff.diff(a, a)

        then:
        ops.size() == 3
        ops.every { it.type == LineDiff.Type.EQUAL }
    }

    def 'a changed middle line becomes DELETE + INSERT'() {
        given:
        def a = ['head', 'old', 'tail']
        def b = ['head', 'new', 'tail']

        when:
        def ops = LineDiff.diff(a, b)
        def types = ops.collect { it.type }

        then:
        // head equal, old deleted, new inserted, tail equal (order of del/ins may vary)
        types.count { it == LineDiff.Type.EQUAL } == 2
        types.count { it == LineDiff.Type.DELETE } == 1
        types.count { it == LineDiff.Type.INSERT } == 1
        ops.find { it.type == LineDiff.Type.DELETE }.text == 'old'
        ops.find { it.type == LineDiff.Type.INSERT }.text == 'new'
    }

    def 'pure insertion is all INSERT against empty'() {
        expect:
        LineDiff.diff([], ['x', 'y']).collect { it.type } ==
                [LineDiff.Type.INSERT, LineDiff.Type.INSERT]
    }

    def 'reconstructs both sides from ops'() {
        given:
        def a = ['a', 'b', 'c', 'd']
        def b = ['a', 'x', 'c', 'e', 'f']

        when:
        def ops = LineDiff.diff(a, b)
        def rebuiltA = ops.findAll { it.type != LineDiff.Type.INSERT }.collect { it.text }
        def rebuiltB = ops.findAll { it.type != LineDiff.Type.DELETE }.collect { it.text }

        then:
        rebuiltA == a
        rebuiltB == b
    }

    // --- Myers diff: correctness against a reference LCS -------------------

    /** Length of the longest common subsequence, by the classic table (reference only). */
    private static int lcs(List<String> a, List<String> b) {
        def dp = new int[a.size() + 1][b.size() + 1]
        for( int i = a.size() - 1; i >= 0; i-- )
            for( int j = b.size() - 1; j >= 0; j-- )
                dp[i][j] = a[i] == b[j] ? dp[i + 1][j + 1] + 1 : Math.max(dp[i + 1][j], dp[i][j + 1])
        return dp[0][0]
    }

    private static List<String> sideA(List<LineDiff.Op> ops) { ops.findAll { it.type != LineDiff.Type.INSERT }*.text }
    private static List<String> sideB(List<LineDiff.Op> ops) { ops.findAll { it.type != LineDiff.Type.DELETE }*.text }

    def 'random inputs: ops rebuild both sides and the diff is minimal'() {
        given: 'a seeded generator over a small alphabet, so lines repeat often'
        def rnd = new Random(42)
        def gen = { int len -> (0..<len).collect { String.valueOf((char) ('a' as char) + rnd.nextInt(4)) } }

        expect:
        (1..500).every {
            def a = gen(rnd.nextInt(30))
            def b = gen(rnd.nextInt(30))
            def ops = LineDiff.diff(a, b)
            def equal = ops.count { it.type == LineDiff.Type.EQUAL }
            sideA(ops) == a && sideB(ops) == b && equal == lcs(a, b)
        }
    }

    def 'deletions come before insertions within a changed block'() {
        expect:
        LineDiff.diff(['h', 'x', 'y', 't'], ['h', 'p', 'q', 't'])*.type ==
                [LineDiff.Type.EQUAL, LineDiff.Type.DELETE, LineDiff.Type.DELETE,
                 LineDiff.Type.INSERT, LineDiff.Type.INSERT, LineDiff.Type.EQUAL]
    }

    def 'pure deletion and the empty diff'() {
        expect:
        LineDiff.diff(['x', 'y'], [])*.type == [LineDiff.Type.DELETE, LineDiff.Type.DELETE]
        LineDiff.diff([], []).isEmpty()
    }

    def 'a custom equality is honoured, and EQUAL keeps run A\'s text'() {
        given:
        def caseless = { String x, String y -> x.equalsIgnoreCase(y) } as java.util.function.BiPredicate<String,String>

        when:
        def ops = LineDiff.diff(['Head', 'MID', 'tail'], ['head', 'mid', 'other'], caseless)

        then:
        ops*.type == [LineDiff.Type.EQUAL, LineDiff.Type.EQUAL, LineDiff.Type.DELETE, LineDiff.Type.INSERT]
        ops[0].text == 'Head' && ops[1].text == 'MID'
    }

    def 'more changes than the cap give a correct whole-block replacement'() {
        given: 'eight changed lines between a shared head and tail, with a cap of four'
        def a = ['h'] + (1..8).collect { "a${it}" as String } + ['t']
        def b = ['h'] + (1..8).collect { "b${it}" as String } + ['t']

        when:
        def r = LineDiff.compute(a, b, null, 4)

        then:
        r.approximate
        sideA(r.ops) == a && sideB(r.ops) == b
        r.ops.first().type == LineDiff.Type.EQUAL && r.ops.last().type == LineDiff.Type.EQUAL

        and: 'within the cap the result is minimal and exact'
        !LineDiff.compute(a, b, null, 16).approximate
    }

    def 'a long file with scattered changes diffs fast and in little memory'() {
        given: '100,000 VCF-like lines with one change in every 500 (the old table needed 40 GB)'
        def a = (0..<100_000).collect { "chr1\t${it}\tA" as String }
        def b = (0..<100_000).collect { it % 500 == 0 ? "chr1\t${it}\tG" as String : "chr1\t${it}\tA" as String }

        when:
        long t0 = System.nanoTime()
        def r = LineDiff.compute(a, b)
        long ms = (System.nanoTime() - t0).intdiv(1_000_000)

        then:
        !r.approximate
        r.ops.count { it.type == LineDiff.Type.DELETE } == 200
        r.ops.count { it.type == LineDiff.Type.INSERT } == 200
        sideA(r.ops) == a && sideB(r.ops) == b
        ms < 10_000
    }
}
