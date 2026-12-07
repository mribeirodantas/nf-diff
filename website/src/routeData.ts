import { defineRouteMiddleware } from '@astrojs/starlight/route-data';
import logo from './assets/nf-diff-logo-animated.svg?raw';

// Inline SVG, not <img>, so the wordmark's currentColor follows the theme.
export const onRequest = defineRouteMiddleware((context) => {
  const { hero } = context.locals.starlightRoute.entry.data;
  if (hero) hero.title = logo;
});
