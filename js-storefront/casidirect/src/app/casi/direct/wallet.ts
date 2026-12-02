/** casiserviceocc LoyaltyController: GET users/{userId}/casiloyalty (LoyaltyService.overview). */
export type LoyaltyFeature =
  | 'wallet' | 'points' | 'benefits' | 'rewards' | 'codes' | 'gifting' | 'group' | 'giftcards' | 'earn';

export interface WalletConsent {
  id: string;
  granted: boolean;
}

export interface WalletGroup {
  name: string;
  /** The signed-in member owns the group. */
  owner: boolean;
  points: string;
  size: number;
  members: { memberNumber: string; you: boolean; owner: boolean }[];
}

export interface GiftCard {
  token: string;
  status: string;
  /** Digital use, as Customer Loyalty Management names it (e.g. ENABLED / DISABLED). */
  digital: string;
  balance: string | null;
  currency: string;
  expiresAt: string | null;
}

export interface Wallet {
  /** false: the shop has no loyalty program (the page says so and nothing else). */
  available: boolean;
  features?: LoyaltyFeature[];
  /** false: no wallet yet; "pending" then means the account itself is still being set up. */
  member?: boolean;
  pending?: boolean;
  memberNumber?: string;
  status?: string;
  consents?: WalletConsent[];
  segments?: string[];
  club?: { id: string; name?: string; member: boolean; tier?: string | null; tiers?: string[] };
  points?: { balance: string; pending: string };
  giftCards?: GiftCard[];
  benefits?: { offerId: string; name: string; description: string | null; validFrom: string | null; validUntil: string | null }[];
  rewards?: { id: string; name: string; description: string; cost: string | null }[];
  promotions?: { id: string; name: string; description: string | null; type: string | null; status: string | null }[];
  group?: WalletGroup | null;
  /** Parts Customer Loyalty Management could not answer, in its own words. */
  notes?: string[];
}

/** Consent IDs of Customer Loyalty Management in the shopper's words; unknown IDs are shown as they are. */
export const CONSENT_LABELS: Record<string, string> = {
  termsOfService: 'I accept the terms of the loyalty program',
  privacyPolicy: 'I have read the privacy policy of the loyalty program',
};

/** "ACTIVE" -> "Active". */
export function words(code: string | null | undefined): string {
  const text = (code ?? '').replace(/_/g, ' ').toLowerCase();
  return text ? text[0].toUpperCase() + text.slice(1) : '';
}
