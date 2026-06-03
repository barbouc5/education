import 'zone.js';

import { bootstrapApplication } from '@angular/platform-browser';
import { Component, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { HttpClient, provideHttpClient } from '@angular/common/http';

@Component({
    selector: 'app-root',
    standalone: true,
    imports: [CommonModule],

    template: `

<div class="layout">

<!-- SIDEBAR -->

<aside class="sidebar">

<div class="logo">

<div class="logo-icon">🎓</div>

<div>
<h2>Scholar GPT</h2>
<p>Génération intelligente</p>
</div>

</div>

<nav>

<a class="active">👨‍🎓 Élèves</a>
<a>📚 Classes</a>
<a>📝 Bulletins</a>
<a>🤖 IA</a>
<a>⚙️ Paramètres</a>

</nav>

</aside>

<!-- MAIN -->

<main class="main-content">

<!-- HEADER -->

<header class="topbar">

    <div>

        <h1>Scholar GPT</h1>

<p>
Génération automatique des bulletins et commentaires IA
</p>

</div>

<button class="export-btn">

    Export PDF

</button>

</header>

<!-- CARD -->

<section class="card">

<div class="card-header">

    <h2>Liste des élèves</h2>

</div>

<!-- TABLE -->

<table class="students-table">

    <thead>

        <tr>
            <th>ID</th>
    <th>Élève</th>
    <th>Moyenne</th>
    <th>Commentaire IA</th>
</tr>

</thead>

<tbody>

<tr *ngFor="let e of eleves">

    <!-- ID -->

    <td>

        {{e.id}}

</td>

<!-- NOM -->

<td class="student-name">

<div class="avatar">

    {{e.nom[0]}}

</div>

<div>

<div class="name">

    {{e.nom}}

</div>

<div class="student-subtitle">

Élève

</div>

</div>

</td>

<!-- MOYENNE -->

<td>

<span
    class="badge"
    [ngClass]="{
'good': e.moyenne >= 14,
    'average': e.moyenne >= 10 && e.moyenne < 14,
    'bad': e.moyenne < 10
}">

{{e.moyenne}} / 20

</span>

</td>

<!-- COMMENTAIRE -->

<td>

<button
    class="generate-btn"
(click)="genererCommentaire(e)">

    Générer commentaire IA

</button>

<div
*ngIf="e.loading"
class="loading">

    Génération IA...

</div>

<div
*ngIf="e.commentaire"
class="comment-box">

    {{e.commentaire}}

</div>

</td>

</tr>

</tbody>

</table>

</section>

</main>

</div>

    `
})
export class AppComponent {

    http = inject(HttpClient);

    eleves:any[] = [];

    constructor() {

        this.http.get<any[]>(
            'http://localhost:8080/api/eleves'
        ).subscribe(data => {

            this.eleves = data;

        });

    }

    genererCommentaire(eleve:any) {

        eleve.loading = true;

        const prompt = `
Génère une appréciation scolaire courte et professionnelle.

    Élève : ${eleve.nom}
Moyenne : ${eleve.moyenne}

sachant que la moyenne est sur 20 :

Si la moyenne est élevée :
    - commentaire positif
- encouragements

Si la moyenne est faible :
    - encouragements pédagogiques
- pistes d'amélioration
    `;

        this.http.post<any>(
            'http://localhost:8080/api/ia/commentaire',
            {
                prompt: prompt
            }
        ).subscribe(response => {

            eleve.commentaire = response.response;

            eleve.loading = false;

        });

    }

}

bootstrapApplication(AppComponent, {
    providers: [
        provideHttpClient()
    ]
});