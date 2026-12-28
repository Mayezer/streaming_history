# Liquid Glass vendor boundary

The engine, DOM snapshotter and tab-bar motion module are vendored from bilalgursen/liquid-glass under MIT. Original runtime code and embedded upstream notices are retained. The ts-nocheck prefix isolates upstream compiler assumptions from the application's stricter unchecked-index checks; Angular adapters remain strictly checked. SHA-256 provenance and the MIT license ship in public/licenses. The browser-only runtime is loaded as a separate lazy chunk.
