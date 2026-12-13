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

import groovy.transform.CompileStatic

/** Comparison of reported versions; incomplete observations do not imply absence. */
@CompileStatic
class ReportedVersionComparison {
    @CompileStatic
    static class Entry {
        String process
        String tool
        List<String> versionsA = []
        List<String> versionsB = []
        boolean completeA
        boolean completeB
        String status
    }

    ReportedVersions runA
    ReportedVersions runB
    List<Entry> entries = []

    boolean isComplete() { runA.complete && runB.complete }
    boolean hasChanges() { entries.any { Entry entry -> entry.status == 'changed' } }
    int changedCount() { entries.count { Entry entry -> entry.status == 'changed' } as int }

    static ReportedVersionComparison compare(ReportedVersions a, ReportedVersions b,
                                             Map<String,String> aliases, ProcessFilter filter) {
        final result = new ReportedVersionComparison(runA: a, runB: b)
        final oldVersions = new TreeMap<String,Map<String,Set<String>>>()
        a.values.each { String process, Map<String,Set<String>> tools ->
            final name = aliases.get(process) ?: process
            if( !oldVersions.containsKey(name) )
                oldVersions.put(name, new TreeMap<String,Set<String>>())
            final merged = oldVersions.get(name)
            tools.each { String tool, Set<String> versions ->
                if( !merged.containsKey(tool) )
                    merged.put(tool, new TreeSet<String>())
                merged.get(tool).addAll(versions)
            }
        }
        final processes = new TreeSet<String>()
        processes.addAll(oldVersions.keySet())
        processes.addAll(b.values.keySet())
        processes.findAll { String process -> filter.accepts(process) }.each { String process ->
            final left = oldVersions.get(process) ?: Collections.<String,Set<String>>emptyMap()
            final right = b.values.get(process) ?: Collections.<String,Set<String>>emptyMap()
            final tools = new TreeSet<String>()
            tools.addAll(left.keySet())
            tools.addAll(right.keySet())
            final completeA = a.completeFor(process) && aliases.every { String from, String to ->
                to != process || a.completeFor(from)
            }
            final completeB = b.completeFor(process)
            tools.each { String tool ->
                final before = new TreeSet<String>(left.get(tool) ?: Collections.<String>emptySet())
                final after = new TreeSet<String>(right.get(tool) ?: Collections.<String>emptySet())
                final onlyA = new TreeSet<String>(before)
                final onlyB = new TreeSet<String>(after)
                onlyA.removeAll(after)
                onlyB.removeAll(before)
                final changed = (completeB && !onlyA.isEmpty()) || (completeA && !onlyB.isEmpty())
                final status = changed ? 'changed' : (completeA && completeB ? 'unchanged' : 'incomplete')
                result.entries.add(new Entry(process: process, tool: tool,
                        versionsA: new ArrayList<String>(before), versionsB: new ArrayList<String>(after),
                        completeA: completeA, completeB: completeB, status: status))
            }
        }
        return result
    }
}
