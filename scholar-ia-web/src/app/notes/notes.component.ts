
export class NotesComponent {
  calculerMoyenne(notes:number[]) {
    return notes.reduce((a,b)=>a+b,0)/notes.length;
  }
}
