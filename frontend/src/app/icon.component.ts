import { Component, input } from '@angular/core';

@Component({
  selector: 'app-icon',
  template: `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.65" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false">
    @switch (name()) {
      @case ('home') { <path d="m3 10 9-7 9 7v10H3zM9 20v-7h6v7"/> }
      @case ('history') { <path d="M3 11a9 9 0 1 1 2 7M3 4v7h7m2-4v5l3 2"/> }
      @case ('discover') { <circle cx="12" cy="12" r="9"/><path d="m16 8-2 6-6 2 2-6z"/> }
      @case ('chart') { <path d="M4 3v17h17M8 15v-4m5 4V6m5 9V9"/> }
      @case ('film') { <rect x="3" y="4" width="18" height="16" rx="2"/><path d="M7 4v16M17 4v16M3 9h4m-4 6h4M17 9h4m-4 6h4M7 12h10"/> }
      @case ('upload') { <path d="M4 15v5h16v-5M12 16V3m-5 5 5-5 5 5"/> }
      @case ('shield') { <path d="m12 3 8 3v6c0 5-8 9-8 9s-8-4-8-9V6zM8 12l3 3 5-6"/> }
      @case ('arrow') { <path d="M4 12h16m-6-6 6 6-6 6"/> }
      @case ('plus') { <path d="M12 4v16M4 12h16"/> }
      @case ('refresh') { <path d="M20 4v6h-6M4 20v-6h6M5 8a8 8 0 0 1 13-3l2 5M4 14l2 5a8 8 0 0 0 13-3"/> }
      @case ('menu') { <path d="M4 6h16M4 12h16M4 18h16"/> }
      @case ('close') { <path d="m5 5 14 14M5 19 19 5"/> }
      @case ('rewatch') { <path d="M4 4v6h6M4 10a8 8 0 1 1 1 8"/><path d="m11 9 5 3-5 3z"/> }
      @case ('more') { <circle cx="5" cy="12" r="1"/><circle cx="12" cy="12" r="1"/><circle cx="19" cy="12" r="1"/> }
      @case ('pause') { <path d="M8 5v14M16 5v14"/> }
      @case ('play') { <path d="m8 4 12 8-12 8z"/> }
      @case ('previous') { <path d="m15 5-7 7 7 7"/> }
      @case ('next') { <path d="m9 5 7 7-7 7"/> }
      @case ('settings') { <path d="M4 6h16M4 12h16M4 18h16"/><circle cx="9" cy="6" r="2"/><circle cx="15" cy="12" r="2"/><circle cx="8" cy="18" r="2"/> }
      @case ('search') { <circle cx="10" cy="10" r="6"/><path d="m15 15 6 6"/> }
      @case ('star') { <path d="m12 3 2.8 5.7 6.2.9-4.5 4.4 1.1 6.2-5.6-3-5.6 3 1.1-6.2L3 9.6l6.2-.9z"/> }
    }
  </svg>`,
})
export class IconComponent { readonly name = input.required<string>(); }
