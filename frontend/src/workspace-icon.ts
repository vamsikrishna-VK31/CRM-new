import {ChangeDetectionStrategy, Component, computed, input} from '@angular/core';

const paths: Record<string, string> = {
  grid: 'M3 3h7v7H3z M14 3h7v7h-7z M3 14h7v7H3z M14 14h7v7h-7z',
  chart: 'M3 3v18h18 M7 16l4-4 3 2 5-6 M16 8h3v3',
  leads: 'M21 12a9 9 0 1 1-9-9 M17 7l4-4 M18 3h3v3 M17 12a5 5 0 1 1-5-5 M12 12h.01',
  people: 'M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2 M13 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0z M22 21v-2a4 4 0 0 0-3-3.9 M16 3.1a4 4 0 0 1 0 7.8',
  cart: 'M2 3h2l2.5 12h12L21 7H5 M9 20h.01 M17 20h.01',
  pipeline: 'M7 3h10v5H7z M3 16h7v5H3z M14 16h7v5h-7z M12 8v4 M6.5 16v-4h11v4',
  tasks: 'M9 4H6a2 2 0 0 0-2 2v14h16V6a2 2 0 0 0-2-2h-3 M9 2h6v5H9z M8 13l2 2 5-5',
  box: 'M12 3l8.5 4.5v9L12 21l-8.5-4.5v-9z M3.5 7.5l8.5 4.6 8.5-4.6 M12 12.1V21 M8 5.2l8.5 4.6',
  stock: 'M3 4h18v4H3z M5 8v12h14V8 M10 12h4',
  tracking: 'M3 8V4h4 M17 4h4v4 M21 16v4h-4 M7 20H3v-4 M7 8v8 M10 8v8 M13 8v8 M17 8v8',
  warehouse: 'M3 21V10l9-7 9 7v11H3z M8 21V11h8v10 M8 15h8 M8 18h8',
  truck: 'M3 5h12v12H3z M15 9h3l3 4v4h-6 M7 21h.01 M17 21h.01',
  wallet: 'M3 6h17v14H3z M3 6l13-3 1 3 M16 11h5v5h-5z M17.7 13.5h.01',
  note: 'M5 3h10l4 4v14H5z M14 3v5h5 M8 12h8 M8 17h7',
  returns: 'M3 9h13a4 4 0 0 1 0 8h-3 M8 4L3 9l5 5',
  reconciliation: 'M4 4h16v16H4z M4 9h16 M8 14h3 M14 15l2 2 3-4',
  collection: 'M5 4h14v16H5z M8 8h8 M8 12h8 M8 16h4 M15 16l1.5 1.5L19 15',
  receipt: 'M5 3l2 2 2-2 3 2 3-2 2 2 2-2v18l-2-2-2 2-3-2-3 2-2-2-2 2z M8 10h8 M8 15h8',
  budget: 'M4 5h16v14H4z M4 10h16 M9 10v9 M15 10v9',
  bell: 'M18 8a6 6 0 1 0-12 0c0 7-3 8-3 8h18s-3-1-3-8 M10 20a2 2 0 0 0 4 0',
  shield: 'M12 22s7-3 7-10V6l-7-3-7 3v6c0 7 7 10 7 10z M9 12l2 2 4-4',
  arrow: 'M4 12h15 M13 6l6 6-6 6',
  refresh: 'M20 8a8 8 0 1 0 0 8 M20 4v4h-4',
  clock: 'M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0z M12 7v5l3 2',
  alert: 'M10.5 4.7l-8 14A1 1 0 0 0 3.4 20h17.2a1 1 0 0 0 .9-1.5l-8-14a1.7 1.7 0 0 0-3 0z M12 9v4 M12 16h.01',
  moon: 'M20 15a8.5 8.5 0 0 1-11-11 8.5 8.5 0 1 0 11 11z',
  sun: 'M12 3v2 M12 19v2 M3 12h2 M19 12h2 M5.6 5.6l1.4 1.4 M17 17l1.4 1.4 M18.4 5.6 17 7 M7 17l-1.4 1.4 M16 12a4 4 0 1 1-8 0 4 4 0 0 1 8 0z',
  menu: 'M4 6h16 M4 12h16 M4 18h16',
};
const sections: Record<string,string> = {
  Dashboard:'grid', 'Business Intelligence':'chart', Leads:'leads', Customers:'people', Sales:'cart',
  'Order Pipeline':'pipeline', Tasks:'tasks', Products:'box', Inventory:'stock', Warehouses:'warehouse', 'Stock Tracking':'tracking',
  Purchases:'truck', Employees:'people', Payments:'wallet', 'Bank Reconciliation':'reconciliation', 'Supplier Settlements':'wallet', Collections:'collection', 'Sales Returns':'returns', Invoices:'note', Expenses:'receipt',
  Budgets:'budget', 'Profit Analytics':'chart', Reports:'note', Notifications:'bell', 'Account security':'shield', Administration:'shield',
};

@Component({
  selector:'crm-workspace-icon', changeDetection:ChangeDetectionStrategy.OnPush,
  host:{'aria-hidden':'true'},
  styles:':host{display:inline-grid;place-items:center;flex:none;width:1em;height:1em}svg{display:block;width:100%;height:100%}',
  template:`<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" focusable="false"><path [attr.d]="path()"/></svg>`,
})
export class WorkspaceIcon {
  readonly name=input.required<string>();
  readonly path=computed(()=>paths[sections[this.name()]??this.name()]??paths['grid']);
}
