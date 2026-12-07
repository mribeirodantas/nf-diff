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
import java.nio.file.Paths

import groovy.transform.CompileStatic
import groovy.util.logging.Slf4j

/**
 * Shared handling of the directories the work-dir layers read: resolving a
 * task's recorded work dir to a local folder, and the note a layer shows when
 * one run's folder is missing. Every layer that reads task work dirs
 * ({@link OutputComparator}, {@link InputComparator}, {@link LogComparator},
 * {@link DagComparator}) and the run archive go through {@link #localDir}, so
 * support for remote work dirs ({@code s3://}, ...) has one place to land.
 */
@Slf4j
@CompileStatic
class WorkDirs {

    /** Which kind of directory a note is about, with the wording for it. */
    static enum Kind {
        WORK('work directory', 'is available', 'is not available'),
        PUBLISHED('published directory', 'exists', 'does not exist')

        final String noun
        final String present
        final String absent

        Kind(String noun, String present, String absent) {
            this.noun = noun
            this.present = present
            this.absent = absent
        }
    }

    private WorkDirs() {}

    /**
     * The local folder for a task's recorded {@code workdir}, or {@code null}
     * when none is recorded, it is not a usable local path (for example a
     * remote {@code s3://} URI), or the folder no longer exists.
     */
    static Path localDir(String workdir) {
        if( !workdir )
            return null
        try {
            return existingDir(Paths.get(workdir), 'work dir')
        }
        catch( Exception e ) {
            log.debug "nf-diff: work dir '${workdir}' is not a usable local path: ${e.message}"
            return null
        }
    }

    /** {@code dir} when it is an existing folder, else {@code null}. {@code what} names it in the debug log. */
    static Path existingDir(Path dir, String what = 'directory') {
        if( dir == null )
            return null
        try {
            return Files.isDirectory(dir) ? dir : null
        }
        catch( Exception e ) {
            log.debug "nf-diff: ${what} '${dir}' is not a usable local path: ${e.message}"
            return null
        }
    }

    /**
     * The note for a layer that could not compare because one run's folder,
     * or both, is missing, e.g. "Run B's work directory is not available
     * locally, so outputs cannot be compared."
     */
    static String unavailableNote(boolean availableA, boolean availableB, String what, Kind kind = Kind.WORK) {
        if( !availableA && !availableB )
            return "Neither ${kind.noun} ${kind.present} locally, so ${what} cannot be compared.".toString()
        final missing = !availableA ? 'A' : 'B'
        return "Run ${missing}'s ${kind.noun} ${kind.absent} locally, so ${what} cannot be compared.".toString()
    }
}
