import { CommonModule } from '@angular/common';
import { Component } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { SidebarComponent } from './shared/ui/sidebar/sidebar.component';
import { HeaderComponent } from './shared/ui/header/header.component'; // Import HeaderComponent

interface NavItem {
  label: string;
  route: string;
  icon: string;
}

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [CommonModule, RouterOutlet, RouterLink, RouterLinkActive, SidebarComponent, HeaderComponent], // Add HeaderComponent to imports
  template: `
    <div class="app-shell">
      <app-sidebar [nav]="nav"></app-sidebar>

      <div class="workspace">
        <app-header></app-header> <!-- Use HeaderComponent -->

        <main class="page">
          <router-outlet />
        </main>
      </div>
    </div>
  `
})
export class AppComponent {
  nav: NavItem[] = [
    { label: 'Dashboard', route: '/dashboard', icon: 'D' },
    { label: 'Eleves', route: '/eleves', icon: 'E' },
    { label: 'Classes', route: '/classes', icon: 'C' },
    { label: 'Enseignants', route: '/enseignants', icon: 'P' },
    { label: 'Cours', route: '/cours', icon: 'M' },
    { label: 'Notes', route: '/notes', icon: 'N' },
    { label: 'Absences', route: '/absences', icon: 'A' },
    { label: 'Bulletins', route: '/bulletins', icon: 'B' },
    { label: 'Intelligence IA', route: '/ia', icon: 'I' },
    { label: 'Scenarios Robot', route: '/scenarios', icon: 'R' },
    { label: 'Administration', route: '/administration', icon: 'S' }
  ];
}
