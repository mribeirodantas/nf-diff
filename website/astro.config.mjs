import { defineConfig } from 'astro/config';
import starlight from '@astrojs/starlight';

// Base path is parameterized so CI can build the same source once per
// published path (e.g. /nf-diff/latest/, /nf-diff/0.6.0/).
const base = process.env.PUBLIC_BASE_PATH ?? '/nf-diff/latest/';

export default defineConfig({
  site: 'https://mribeirodantas.github.io',
  base,
  integrations: [
    starlight({
      title: 'nf-diff',
      description:
        'A Nextflow plugin that diffs two pipeline runs and renders a self-contained HTML report of everything that changed.',
      social: [
        { icon: 'github', label: 'GitHub', href: 'https://github.com/mribeirodantas/nf-diff' },
      ],
      editLink: {
        baseUrl: 'https://github.com/mribeirodantas/nf-diff/edit/main/website/src/content/docs/',
      },
      routeMiddleware: './src/routeData.ts',
      components: {
        SiteTitle: './src/components/SiteTitle.astro',
        Banner: './src/components/Banner.astro',
      },
      sidebar: [
        { label: 'Home', link: '/' },
        {
          label: 'Getting started',
          items: ['getting-started/installation', 'getting-started/quickstart'],
        },
        { label: 'Gallery', slug: 'gallery' },
        {
          label: 'Guides',
          items: ['guides/choose-runs', 'guides/compare-files', 'guides/run-archive'],
        },
        {
          label: 'Continuous integration',
          items: [
            { label: 'Overview', slug: 'ci/overview' },
            'ci/cache-backed-baseline',
            'ci/dual-run',
            'ci/failure-logs',
          ],
        },
        {
          label: 'Reference',
          items: ['reference/cli', 'reference/output', 'reference/github-action'],
        },
        {
          label: 'Concepts',
          items: ['concepts/layers', 'concepts/meaningful-changes', 'concepts/how-it-works', 'concepts/limitations'],
        },
        {
          label: 'Development',
          collapsed: true,
          items: ['development/build', 'development/release'],
        },
      ],
      customCss: [
        '@fontsource-variable/mona-sans/wdth.css',
        '@fontsource/monaspace-argon/400.css',
        '@fontsource/monaspace-argon/500.css',
        '@fontsource/monaspace-argon/700.css',
        './src/styles/custom.css',
      ],
    }),
  ],
});
