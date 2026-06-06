import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, Output } from '@angular/core';
import { Eleve } from '../../../core/models/scholar.models'; // Import Eleve interface

@Component({
  selector: 'app-student-table',
  standalone: true,
  imports: [CommonModule],
  template: `
    <div class="data-table glass-panel">
      <div class="table-row head">
        <span>Eleve</span>
        <span>Classe</span>
        <span>Moyenne</span>
        <span>Absences</span>
        <span>Actions</span>
      </div>
      <button class="table-row selectable"
              *ngFor="let student of students"
              type="button"
              (click)="selectStudent.emit(student)">
        <span class="identity"><i>{{ initials(student) }}</i><b>{{ student.prenom }} {{ student.nom }}</b><small>{{ student.numeroEleve }}</small></span>
        <span>{{ student.classeLibelle }}</span>
        <span><b [class.warn]="(student.moyenne ?? 0) < 10">{{ student.moyenne }}/20</b></span>
        <span>{{ student.absences }}</span>
        <div class="actions-row">
          <button class="ghost-button">Voir</button>
          <button class="primary-button">Editer</button>
        </div>
      </button>
    </div>
  `
})
export class StudentTableComponent {
  @Input() students: Eleve[] = [];
  @Output() selectStudent = new EventEmitter<Eleve>();

  initials(eleve: Eleve): string {
    return `${eleve.prenom?.[0] ?? ''}${eleve.nom?.[0] ?? ''}`.toUpperCase();
  }
}