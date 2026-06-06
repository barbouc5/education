import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, Output } from '@angular/core';
import { FormsModule } from '@angular/forms';

@Component({
  selector: 'app-search-bar',
  standalone: true,
  imports: [CommonModule, FormsModule],
  template: `
    <input
      type="search"
      [placeholder]="placeholder"
      [(ngModel)]="query"
      (ngModelChange)="queryChange.emit($event)"
    />
  `
})
export class SearchBarComponent {
  @Input() placeholder = 'Rechercher...';
  @Input() query = '';
  @Output() queryChange = new EventEmitter<string>();
}