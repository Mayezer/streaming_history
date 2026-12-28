import { mountButtonMotion } from './button-motion';

export interface GlassSurface { dirty(): void; destroy(): void; }
export interface SurfaceOptions {
  button?: boolean; floating?: boolean; pull?: boolean; follows?: boolean;
  flash?: number; lens?: boolean; tab?: { up: number; size: number };
}

// CSS draws the material; the original TypeScript springs move it. No WebGL
// context, shader compilation or DOM-to-canvas snapshot runs during navigation.
export function mountSurface(host: HTMLElement, options: SurfaceOptions = {}): GlassSurface {
  if (options.button) return mountButtonMotion(host, options);
  host.setAttribute('data-liquid-material', '');
  return { dirty() {}, destroy() { host.removeAttribute('data-liquid-material'); } };
}
