import { CommonModule } from '@angular/common';
import { Component, Input } from '@angular/core';

@Component({
  selector: 'app-ai-comment',
  standalone: true,
  imports: [CommonModule],
  template: `
    <article class="glass-panel result-panel">
      <h3>Sortie IA</h3>
      <p>{{ comment }}</p>
    </article>
  `
})
export class AiCommentComponent {
  @Input() comment: string | null = null;
}