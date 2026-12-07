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

import java.nio.file.Files
import java.nio.file.Path

import spock.lang.Specification
import spock.lang.TempDir

class WorkDirsTest extends Specification {

    @TempDir
    Path tmp

    def 'localDir returns null for a missing or unusable work dir'() {
        expect:
        WorkDirs.localDir(null) == null
        WorkDirs.localDir('') == null
        WorkDirs.localDir(tmp.resolve('gone').toString()) == null
        WorkDirs.localDir('s3://bucket/work/ab/cdef') == null
    }

    def 'localDir returns null for a regular file'() {
        given:
        final file = Files.createFile(tmp.resolve('f.txt'))

        expect:
        WorkDirs.localDir(file.toString()) == null
    }

    def 'localDir returns an existing local directory'() {
        given:
        final dir = Files.createDirectories(tmp.resolve('work/ab/cdef'))

        expect:
        WorkDirs.localDir(dir.toString()) == dir
    }

    def 'existingDir keeps directories and drops anything else'() {
        given:
        final dir = Files.createDirectories(tmp.resolve('results'))

        expect:
        WorkDirs.existingDir(dir) == dir
        WorkDirs.existingDir(null) == null
        WorkDirs.existingDir(tmp.resolve('missing')) == null
    }

    def 'unavailableNote for #availableA/#availableB (#kind)'() {
        expect:
        WorkDirs.unavailableNote(availableA, availableB, what, kind) == note

        where:
        availableA | availableB | what                | kind                    | note
        false      | false      | 'outputs'           | WorkDirs.Kind.WORK      | 'Neither work directory is available locally, so outputs cannot be compared.'
        true       | false      | 'inputs'            | WorkDirs.Kind.WORK      | "Run B's work directory is not available locally, so inputs cannot be compared."
        false      | true       | 'logs'              | WorkDirs.Kind.WORK      | "Run A's work directory is not available locally, so logs cannot be compared."
        false      | false      | 'published outputs' | WorkDirs.Kind.PUBLISHED | 'Neither published directory exists locally, so published outputs cannot be compared.'
        false      | true       | 'published outputs' | WorkDirs.Kind.PUBLISHED | "Run A's published directory does not exist locally, so published outputs cannot be compared."
    }

    def 'unavailableNote defaults to the work-directory wording'() {
        expect:
        WorkDirs.unavailableNote(true, false, 'outputs') ==
                "Run B's work directory is not available locally, so outputs cannot be compared."
    }
}
