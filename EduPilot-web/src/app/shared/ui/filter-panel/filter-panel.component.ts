import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, Output } from '@angular/core';
import { FormsModule } from '@angular/forms';

@Component({
  selector: 'app-filter-panel',
  standalone: true,
  imports: [CommonModule, FormsModule],
  template: `
    <select [(ngModel)]="selectedFilter" (ngModelChange)="filterChange.emit($event)">
      <option *ngFor="let option of options" [value]="option.value">{{ option.label }}</option>
    </select>
  `
})
export class FilterPanelComponent {
  @Input() options: { label: string; value: string }[] = [];
  @Input() selectedFilter = '';
  @Output() filterChange = new EventEmitter<string>();
}