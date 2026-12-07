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

/**
 * Exercises {@link ConfigLoader} against a real on-disk {@code nextflow.config},
 * verifying that profiles and {@code -c} files are applied, that the result is
 * flattened to dotted keys, and that the {@code params} scope is excluded (it is
 * owned by the Parameters layer).
 */
class ConfigLoaderTest extends Specification {

    @TempDir
    Path projectDir

    private final ConfigLoader loader = new ConfigLoader()

    private void writeConfig(String content) {
        Files.write(projectDir.resolve('nextflow.config'), content.getBytes('UTF-8'))
    }

    def 'resolves the base config, flattened to dotted keys'() {
        given:
        writeConfig('''
            process { cpus = 2; memory = '1 GB' }
            docker.enabled = false
        '''.stripIndent())

        when:
        def cfg = loader.resolve('nextflow run main.nf', projectDir)

        then:
        cfg['process.cpus'] == '2'
        cfg['process.memory'] == '1 GB'
        cfg['docker.enabled'] == 'false'
    }

    def 'exposes lineage.store.location, including one set by a profile'() {
        given:
        writeConfig('''
            lineage { enabled = true }
            profiles { custom { lineage.store.location = 'my-lineage' } }
        '''.stripIndent())

        expect:
        ConfigLoader.resolveCached('nextflow run main.nf', projectDir)['lineage.store.location'] == null
        LineageStore.configuredLocation('nextflow run main.nf -profile custom', projectDir, null) == 'my-lineage'
    }

    def 'a replacement config is used in place of nextflow.config'() {
        given: 'the project config, a replacement for it, and a -c file'
        writeConfig('''
            process.cpus = 1
            docker.enabled = true
        '''.stripIndent())
        def replacement = projectDir.resolve('moved.config')
        Files.write(replacement, '''
            process.cpus = 4
            profiles { big { process.cpus = 32 } }
        '''.stripIndent().getBytes('UTF-8'))
        Files.write(projectDir.resolve('extra.config'), "process.memory = '2 GB'\n".getBytes('UTF-8'))

        when:
        def cfg = loader.resolve('nextflow run main.nf -c extra.config', projectDir, null, replacement)
        def big = loader.resolve('nextflow run main.nf -profile big', projectDir, null, replacement)

        then: 'the replacement wins, the original is not read, and -c still applies on top'
        cfg['process.cpus'] == '4'
        !cfg.containsKey('docker.enabled')
        cfg['process.memory'] == '2 GB'

        and: 'profiles defined in the replacement are honoured'
        big['process.cpus'] == '32'
    }

    def 'a replacement config is ignored for a run launched with -C'() {
        given:
        Files.write(projectDir.resolve('only.config'), 'process.cpus = 7\n'.getBytes('UTF-8'))
        def replacement = projectDir.resolve('moved.config')
        Files.write(replacement, 'process.cpus = 4\n'.getBytes('UTF-8'))

        expect:
        loader.resolve('nextflow run main.nf -C only.config', projectDir, null, replacement)['process.cpus'] == '7'
    }

    def 'missingConfigFiles lists -c and -C files that no longer exist'() {
        given:
        Files.write(projectDir.resolve('here.config'), 'x = 1\n'.getBytes('UTF-8'))

        expect:
        ConfigLoader.missingConfigFiles('nextflow run main.nf -c here.config -c gone.config -C=/no/such.config', projectDir) ==
                ['gone.config', '/no/such.config']
        ConfigLoader.missingConfigFiles('nextflow run main.nf', projectDir) == []
        ConfigLoader.missingConfigFiles(null, projectDir) == []
    }

    def 'applies the selected profile'() {
        given:
        writeConfig('''
            process.cpus = 1
            docker.enabled = false
            profiles {
                docker { docker.enabled = true; process.cpus = 8 }
                test   { process.memory = '4 GB' }
            }
        '''.stripIndent())

        when:
        def base   = loader.resolve('nextflow run main.nf', projectDir)
        def docker = loader.resolve('nextflow run main.nf -profile docker', projectDir)

        then: 'the docker profile overrides the base values'
        base['docker.enabled'] == 'false'
        base['process.cpus'] == '1'
        docker['docker.enabled'] == 'true'
        docker['process.cpus'] == '8'
    }

    def 'excludes the params scope (owned by the Parameters layer)'() {
        given:
        writeConfig('''
            params.input = 'data.csv'
            process.cpus = 1
        '''.stripIndent())

        when:
        def cfg = loader.resolve('nextflow run main.nf', projectDir)

        then:
        cfg['process.cpus'] == '1'
        !cfg.keySet().any { it == 'params' || it.startsWith('params.') }
    }

    def 'merges an extra -c config file over the base config'() {
        given:
        writeConfig('process.cpus = 1\n')
        Files.write(projectDir.resolve('extra.config'), "process.cpus = 16\n".getBytes('UTF-8'))

        when:
        def base = loader.resolve('nextflow run main.nf', projectDir)
        def withC = loader.resolve('nextflow run main.nf -c extra.config', projectDir)

        then:
        base['process.cpus'] == '1'
        withC['process.cpus'] == '16'
    }

    def 'passes CLI params to config expressions'() {
        given:
        writeConfig('process.cpus = params.max_cpus\n')

        when:
        def two = loader.resolve('nextflow run main.nf --max_cpus 2', projectDir)
        def one = loader.resolve('nextflow run main.nf --max_cpus 1', projectDir)

        then:
        two['process.cpus'] == '2'
        one['process.cpus'] == '1'
    }

    def 'honours -C by replacing the default config'() {
        given:
        writeConfig('process.cpus = 1\ndocker.enabled = true\n')
        Files.write(projectDir.resolve('only.config'), "process.cpus = 32\n".getBytes('UTF-8'))

        when:
        def cfg = loader.resolve('nextflow run main.nf -C only.config', projectDir)

        then:
        cfg['process.cpus'] == '32'
        !cfg.containsKey('docker.enabled')
    }

    def 'finds the per-commit asset clone by full or abbreviated revision'() {
        given:
        def clone = projectDir.resolve('.repos/nf-core/demo/clones/671a0726cb489b22')
        Files.createDirectories(clone)

        expect:
        ConfigLoader.cloneFor(projectDir, 'nf-core/demo', '671a0726cb') == clone
        ConfigLoader.cloneFor(projectDir, 'nf-core/demo', '671a0726cb489b22') == clone
        ConfigLoader.cloneFor(projectDir, 'nf-core/demo', 'deadbeef') == null
        ConfigLoader.cloneFor(projectDir, 'nf-core/demo', null) == null
        ConfigLoader.cloneFor(projectDir, 'nf-core/other', '671a0726cb') == null
    }

    def 'does not mistake a following option for the -c config path'() {
        given: 'a real extra config that only takes effect if -c parses correctly'
        writeConfig('process.cpus = 1\n')
        Files.write(projectDir.resolve('extra.config'), "process.cpus = 16\n".getBytes('UTF-8'))

        when: 'a bare -c is immediately followed by another -c option, then the real path'
        def cfg = loader.resolve('nextflow run main.nf -c -c extra.config', projectDir)

        then: 'the first -c does not swallow the second, so extra.config still merges in'
        cfg['process.cpus'] == '16'
    }

    def 'resolves no user config keys when there is no config file'() {
        when: 'the project has no nextflow.config'
        def cfg = loader.resolve('nextflow run main.nf', projectDir)

        then: 'no user-defined config scopes are present'
        !cfg.containsKey('process.cpus')
        !cfg.keySet().any { it.startsWith('docker.') }
        !cfg.keySet().any { it.startsWith('process.') }
    }
}
