/** casiserviceocc ProductRegistrationController: GET/POST users/{userId}/casiproducts. */
export interface RegisteredProduct {
  serial: string;
  code: string;
  name: string;
  status: string;
  purchaseDate: string | null;
  warranty: string | null;
  warrantyUntil: string | null;
  planUntil: string | null;
  planActive: boolean;
  /** The CASI Direct order it came with, if any. */
  order: string | null;
  description: string;
}

export interface UnlinkedPlan {
  order: string;
  count: number;
  date: string | null;
}

export interface ProductOverview {
  products: RegisteredProduct[];
  unlinkedPlans: UnlinkedPlan[];
  registrable: { code: string; prefix: string }[];
  warrantyYears: number;
}

/** Where a kit was bought (the server's ProductRegistrationService.PURCHASED_AT). */
export const PURCHASED_AT = [
  { key: 'store', label: 'In a store' },
  { key: 'gift', label: 'It was a gift' },
  { key: 'online', label: 'Online, somewhere else' },
];

const ALPHABET = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';
const SERIAL = /^CASI-([A-Z]{2})-([0-9A-Z]{4})-([0-9A-Z]{3})([0-9A-Z])$/;

/** "casi sk 7k4q92xd" -> "CASI-SK-7K4Q-92XD"; "" when it cannot be one (as CasiSerials.normalize). */
export function normalizeSerial(input: string): string {
  let plain = (input ?? '').toUpperCase().replace(/[^0-9A-Z]/g, '');
  if (plain.startsWith('CASI')) {
    plain = plain.slice(4);
  }
  if (plain.length !== 10) {
    return '';
  }
  const body = plain.slice(2).replace(/O/g, '0').replace(/[IL]/g, '1');
  return `CASI-${plain.slice(0, 2)}-${body.slice(0, 4)}-${body.slice(4)}`;
}

/** True when the check character fits (as CasiSerials.productFor, without the product list). */
export function serialLooksRight(input: string): boolean {
  const match = SERIAL.exec(normalizeSerial(input));
  if (!match) {
    return false;
  }
  const [, prefix, a, b, check] = match;
  const plain = a + b;
  if ([...plain].some((c) => !ALPHABET.includes(c))) {
    return false;
  }
  const text = prefix + plain;
  let sum = 0;
  for (let i = 0; i < text.length; i++) {
    sum += Math.max(0, ALPHABET.indexOf(text[i])) * (i + 1);
  }
  return ALPHABET[sum % ALPHABET.length] === check;
}

/** Products whose serial is in the box (the server setting casiserviceocc.direct.registrable). */
export const REGISTRABLE = ['CASI-D-STARTER', 'CASI-D-BUNDLE'];
