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

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

import groovy.transform.CompileStatic
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import org.yaml.snakeyaml.error.YAMLException
import org.yaml.snakeyaml.nodes.MappingNode
import org.yaml.snakeyaml.nodes.Node
import org.yaml.snakeyaml.nodes.NodeTuple
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.Tag

/**
 * Tool versions reported in task outputs or an explicitly supplied merged
 * versions file. Values are observations, not an inventory of installed tools.
 */
@CompileStatic
class ReportedVersions {
    Map<String,Map<String,Set<String>>> values = new TreeMap<String,Map<String,Set<String>>>()
    List<String> warnings = []
    boolean complete = true
    Set<Path> inputFiles = new LinkedHashSet<Path>()
    private Set<String> incompleteProcesses = new HashSet<String>()
    private boolean globallyIncomplete = false

    boolean completeFor(String process) {
        return !globallyIncomplete && (complete || !incompleteProcesses.isEmpty()) &&
                !incompleteProcesses.contains(process)
    }

    static ReportedVersions read(RunSnapshot run, Path explicitFile, ProcessFilter filter) {
        final result = new ReportedVersions()
        if( explicitFile != null ) {
            result.inputFiles.add(explicitFile)
            result.readFile(explicitFile, null, filter)
            return result
        }

        final missing = new TreeMap<String,Integer>()
        int selected = 0
        run.tasks.each { TaskInfo task ->
            final process = task.process ?: '(unknown)'
            if( filter.accepts(process) ) {
                selected++
                final dir = WorkDirs.localDir(task.workdir)
                final file = dir?.resolve('versions.yml')
                if( file != null )
                    result.inputFiles.add(file)
                if( file == null || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !Files.isReadable(file) )
                    missing.put(process, (missing.get(process) ?: 0) + 1)
                else
                    result.readFile(file, process, filter)
            }
        }
        if( selected == 0 )
            result.problem('No selected tasks were available for versions.yml discovery.')
        missing.each { String process, Integer count ->
            result.problem("${process}: versions.yml or its work directory is unavailable for ${count} task(s).".toString(), process)
        }
        return result
    }

    private void readFile(Path file, String taskProcess, ProcessFilter filter) {
        if( !Files.isRegularFile(file) || !Files.isReadable(file) ) {
            problem("${file}: versions file is not readable.".toString(), taskProcess)
            return
        }

        Node root
        try {
            // Composing nodes avoids constructing arbitrary YAML objects and
            // preserves unquoted versions such as 1.10 rather than parsing them as numbers.
            final yaml = new Yaml(new SafeConstructor(new LoaderOptions()))
            root = Files.newBufferedReader(file, StandardCharsets.UTF_8).withCloseable { Reader reader ->
                yaml.compose(reader)
            }
        }
        catch( IOException e ) {
            problem("${file}: cannot read versions file: ${e.message}".toString(), taskProcess)
            return
        }
        catch( YAMLException e ) {
            final detail = e.message?.readLines()?.find { String line -> line.trim() }
            problem("${file}: invalid versions YAML${detail ? ': ' + detail : ''}".toString(), taskProcess)
            return
        }
        catch( SecurityException e ) {
            problem("${file}: cannot read versions file: ${e.message}".toString(), taskProcess)
            return
        }

        if( !(root instanceof MappingNode) || root.tag != Tag.MAP ) {
            problem("${file}: expected a mapping of processes to tools and versions.".toString(), taskProcess)
            return
        }
        MappingNode mapping = (MappingNode) root
        if( mapping.value.size() == 1 ) {
            final entry = mapping.value[0]
            if( scalar(entry.keyNode) == 'versions' && entry.valueNode instanceof MappingNode ) {
                final inner = (MappingNode) entry.valueNode
                if( inner.value.any { NodeTuple item -> item.valueNode instanceof MappingNode } )
                    mapping = inner
            }
        }
        if( mapping.value.isEmpty() ) {
            problem("${file}: versions mapping is empty.".toString(), taskProcess)
            return
        }

        final grouped = mapping.value.any { NodeTuple item -> item.valueNode instanceof MappingNode }
        if( !grouped && taskProcess != null ) {
            readTools(file, taskProcess, mapping, filter, taskProcess)
            return
        }
        final seen = new HashSet<String>()
        mapping.value.each { NodeTuple item ->
            final process = scalar(item.keyNode)
            if( !process ) {
                problem("${file}: expected a process-to-tools mapping.".toString(), taskProcess)
            }
            else if( !(item.valueNode instanceof MappingNode) || item.valueNode.tag != Tag.MAP ) {
                if( filter.accepts(process) )
                    toolProblem("${file}: expected a process-to-tools mapping for '${process}'.".toString(), taskProcess, process)
            }
            else {
                if( !seen.add(process) && filter.accepts(process) )
                    toolProblem("${file}: duplicate process '${process}'.".toString(), taskProcess, process)
                readTools(file, process, (MappingNode) item.valueNode, filter, taskProcess)
            }
        }
        if( taskProcess != null && !seen.contains(taskProcess) )
            problem("${file}: no versions reported for task process '${taskProcess}'.".toString(), taskProcess)
    }

    private void readTools(Path file, String process, MappingNode tools, ProcessFilter filter, String taskProcess) {
        if( tools.value.isEmpty() ) {
            if( filter.accepts(process) )
                toolProblem("${file}: no versions reported for process '${process}'.".toString(), taskProcess, process)
            return
        }
        final seen = new HashSet<String>()
        tools.value.each { NodeTuple item ->
            final tool = scalar(item.keyNode)
            final version = scalar(item.valueNode)
            if( !tool || !version ) {
                if( filter.accepts(process) )
                    toolProblem("${file}: expected a tool name and scalar version for process '${process}'.".toString(), taskProcess, process)
            }
            else if( filter.accepts(process) ) {
                if( !seen.add(tool) )
                    toolProblem("${file}: duplicate tool '${tool}' for process '${process}'.".toString(), taskProcess, process)
                Map<String,Set<String>> byTool = values.get(process)
                if( byTool == null ) {
                    byTool = new TreeMap<String,Set<String>>()
                    values.put(process, byTool)
                }
                if( !byTool.containsKey(tool) )
                    byTool.put(tool, new TreeSet<String>())
                byTool.get(tool).add(version)
            }
        }
    }

    private static String scalar(Node node) {
        if( !(node instanceof ScalarNode) || !(node.tag in [Tag.STR, Tag.INT, Tag.FLOAT, Tag.BOOL, Tag.TIMESTAMP]) )
            return null
        final value = ((ScalarNode) node).value
        return value?.trim() ? value : null
    }

    private void toolProblem(String message, String taskProcess, String reportedProcess) {
        problem(message, taskProcess ?: reportedProcess)
        if( taskProcess != null )
            incompleteProcesses.add(reportedProcess)
    }

    private void problem(String message, String process = null) {
        complete = false
        if( process == null )
            globallyIncomplete = true
        else
            incompleteProcesses.add(process)
        if( !warnings.contains(message) )
            warnings.add(message)
    }
}
