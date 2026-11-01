import { DatePipe, registerLocaleData } from '@angular/common';
import localeFr from '@angular/common/locales/fr';
import { Pipe, PipeTransform } from '@angular/core';

registerLocaleData(localeFr);

/** Same French presentation in version details, persisted audits and execution reports. */
@Pipe({ name: 'frenchDate', standalone: true })
export class FrenchDatePipe implements PipeTransform {
  private readonly date = new DatePipe('fr-FR');
  transform(value: string | Date | null | undefined, timezone?: string): string | null {
    return this.date.transform(value, 'dd MMM yyyy, HH:mm:ss O', timezone);
  }
}
