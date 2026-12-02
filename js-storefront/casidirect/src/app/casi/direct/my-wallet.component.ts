import { DatePipe } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { GlobalMessageService, GlobalMessageType, OccEndpointsService, UserIdService } from '@spartacus/core';
import { Observable } from 'rxjs';
import { map, switchMap, take } from 'rxjs/operators';
import { errorMessage } from './newsletter';
import { CONSENT_LABELS, GiftCard, LoyaltyFeature, Wallet, words } from './wallet';

/**
 * My Account > My wallet (CMS flex component "CasiMyWalletComponent" on /my-account/wallet): the consumer's wallet in
 * SAP Customer Loyalty Management. Which parts are shown is the shop's feature list, sent with the wallet: status and
 * consents always; points, benefits, rewards, discount codes, gifting, a household group and gift cards when the shop
 * has them. Every change answers with the wallet again, so the page shows what the loyalty system says, not a guess.
 * Set up by core-customize/casi-data/25_casidirect_loyalty.groovy.
 */
@Component({
  selector: 'casi-my-wallet',
  imports: [DatePipe, FormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="casi-wallet" aria-labelledby="casi-wallet-title">
      <h2 id="casi-wallet-title">My wallet</h2>

      @if (failure()) {
        <p class="casi-wallet-error" role="alert">{{ failure() }}</p>
      }
      @if (loading()) {
        <p>Loading your wallet...</p>
      }

      @if (wallet(); as w) {
        @if (!w.available) {
          <p>This shop has no loyalty program yet.</p>
        } @else if (!w.member) {
          <div class="casi-wallet-card">
            @if (w.pending) {
              <p>Your account is still being set up. Your wallet will be here in a moment.</p>
              <button class="btn btn-secondary" type="button" [disabled]="busy()" (click)="load()">Look again</button>
            } @else {
              <p>You are not in the loyalty program yet. Joining is free and takes one click.</p>
              <button class="btn btn-primary" type="button" [disabled]="busy()" (click)="act('POST', 'join', null, 'Welcome to the loyalty program.')">
                Join the loyalty program
              </button>
            }
          </div>
        } @else {
          <div class="casi-wallet-grid">
            <div class="casi-wallet-card">
              <h3>Membership</h3>
              <dl>
                <dt>Member number</dt>
                <dd><code>{{ w.memberNumber || '-' }}</code></dd>
                <dt>Wallet</dt>
                <dd>{{ label(w.status) }}</dd>
                <dt>Club</dt>
                <dd>{{ w.club?.name || 'Loyalty program' }}{{ w.club?.member ? '' : ' (not joined)' }}</dd>
                <dt>Tier</dt>
                <dd>{{ w.club?.tier || 'none yet' }}</dd>
              </dl>
              @if (w.club && !w.club.member) {
                <button class="btn btn-secondary btn-sm" type="button" [disabled]="busy()" (click)="act('POST', 'join', null, 'You joined the club.')">
                  Join the club
                </button>
              }
            </div>

            @if (has('points') && w.points) {
              <div class="casi-wallet-card casi-wallet-points">
                <h3>Points</h3>
                <p class="casi-wallet-balance">{{ w.points.balance }}</p>
                <p>{{ pending(w.points.pending) ? w.points.pending + ' more are pending' : 'No points pending' }}</p>
              </div>
            }
          </div>

          @if (w.consents?.length) {
            <div class="casi-wallet-card">
              <h3>Consents</h3>
              @for (c of w.consents; track c.id) {
                <label class="casi-wallet-check">
                  <input type="checkbox" [checked]="c.granted" [disabled]="busy()"
                         (change)="act('PUT', 'consents', consentBody(c.id, !c.granted), 'Your consent is saved.')" />
                  {{ consentLabels[c.id] || c.id }}
                </label>
              }
            </div>
          }

          @if (has('benefits')) {
            <div class="casi-wallet-card">
              <h3>Your benefits</h3>
              @if (!w.benefits?.length) {
                <p>You have no offers at the moment.</p>
              }
              <ul class="casi-wallet-list">
                @for (b of w.benefits ?? []; track b.offerId) {
                  <li>
                    <strong>{{ b.name }}</strong>
                    @if (b.description) { <span> - {{ b.description }}</span> }
                    @if (b.validUntil) { <span class="casi-wallet-muted"> (until {{ b.validUntil | date: 'longDate' }})</span> }
                  </li>
                }
              </ul>
            </div>
          }

          @if (has('rewards')) {
            <div class="casi-wallet-card">
              <h3>Rewards</h3>
              @if (!w.rewards?.length) {
                <p>There are no rewards to choose from yet.</p>
              }
              <ul class="casi-wallet-list">
                @for (r of w.rewards ?? []; track r.id) {
                  <li>
                    <strong>{{ r.name }}</strong>
                    @if (r.cost) { <span> - {{ r.cost }} points</span> }
                    @if (r.description) { <span class="casi-wallet-muted"> {{ r.description }}</span> }
                    <button class="btn btn-secondary btn-sm" type="button" [disabled]="busy()"
                            (click)="act('POST', 'rewards/' + enc(r.id) + '/exchange', null, 'You got ' + r.name + '.')">
                      Get it
                    </button>
                  </li>
                }
              </ul>
            </div>
          }

          @if (has('codes')) {
            <div class="casi-wallet-card">
              <h3>Discount codes</h3>
              @if (!w.promotions?.length) {
                <p>There are no promotions with a personal code at the moment.</p>
              }
              @if (code()) {
                <p class="casi-wallet-code" role="status">Your code: <code>{{ code() }}</code></p>
              }
              <ul class="casi-wallet-list">
                @for (p of w.promotions ?? []; track p.id) {
                  <li>
                    <strong>{{ p.name }}</strong>
                    @if (p.description) { <span class="casi-wallet-muted"> {{ p.description }}</span> }
                    <button class="btn btn-secondary btn-sm" type="button" [disabled]="busy()" (click)="issueCode(p.id)">
                      Get my code
                    </button>
                  </li>
                }
              </ul>
            </div>
          }

          @if (has('gifting')) {
            <form class="casi-wallet-card casi-wallet-form" (ngSubmit)="gift()" aria-labelledby="casi-wallet-gift">
              <h3 id="casi-wallet-gift">Give points</h3>
              <p>Ask the other member for the member number in their wallet.</p>
              <label>
                Member number
                <input class="form-control" name="giftTo" [(ngModel)]="giftTo" autocomplete="off" required />
              </label>
              <label>
                Points
                <input class="form-control" type="number" min="1" step="1" name="giftPoints" [(ngModel)]="giftPoints" required />
              </label>
              <label>
                Message (optional)
                <input class="form-control" name="giftReason" [(ngModel)]="giftReason" maxlength="200" />
              </label>
              <button class="btn btn-primary" type="submit" [disabled]="busy() || !giftTo.trim() || !(giftPoints > 0)">Give</button>
            </form>
          }

          @if (has('group')) {
            <div class="casi-wallet-card casi-wallet-form">
              <h3>Household group</h3>
              @if (w.group; as g) {
                <p>
                  <strong>{{ g.name }}</strong>: {{ g.size }} {{ g.size === 1 ? 'member' : 'members' }},
                  {{ g.points }} points together.
                </p>
                <ul class="casi-wallet-list">
                  @for (m of g.members; track $index) {
                    <li>
                      {{ m.you ? 'You' : 'Member ' + (m.memberNumber || '(unknown)') }}{{ m.owner ? ' (owner)' : '' }}
                      @if (g.owner && !m.you && m.memberNumber) {
                        <button class="btn btn-link btn-sm" type="button" [disabled]="busy()"
                                (click)="act('DELETE', 'group/members/' + enc(m.memberNumber), null, 'The member left the group.')">
                          Remove
                        </button>
                      }
                    </li>
                  }
                </ul>
                @if (g.owner) {
                  <label>
                    Add a member by member number
                    <input class="form-control" name="groupMember" [(ngModel)]="groupMember" autocomplete="off" />
                  </label>
                  <button class="btn btn-secondary" type="button" [disabled]="busy() || !groupMember.trim()" (click)="addMember()">Add</button>
                }
                <button class="btn btn-link" type="button" [disabled]="busy()"
                        (click)="act('DELETE', 'group', null, g.owner ? 'The group is deleted.' : 'You left the group.')">
                  {{ g.owner ? 'Delete the group' : 'Leave the group' }}
                </button>
              } @else {
                <p>Collect points together: start a group and add the people you live with.</p>
                <label>
                  Name of the group
                  <input class="form-control" name="groupName" [(ngModel)]="groupName" maxlength="60" />
                </label>
                <button class="btn btn-secondary" type="button" [disabled]="busy() || !groupName.trim()" (click)="createGroup()">
                  Start a group
                </button>
              }
            </div>
          }

          @if (has('giftcards')) {
            <div class="casi-wallet-card casi-wallet-form">
              <h3>Gift cards</h3>
              @if (!w.giftCards?.length) {
                <p>There are no gift cards in your wallet.</p>
              }
              <ul class="casi-wallet-list">
                @for (card of w.giftCards ?? []; track card.token) {
                  <li>
                    <code>{{ card.token }}</code>:
                    {{ card.balance ?? '?' }} {{ card.currency }}, {{ label(card.status) }}
                    @if (card.expiresAt) { <span class="casi-wallet-muted"> until {{ card.expiresAt | date: 'longDate' }}</span> }
                    <label class="casi-wallet-check">
                      <input type="checkbox" [checked]="digitalOn(card)" [disabled]="busy()"
                             (change)="act('PUT', 'giftcards/' + enc(card.token) + '/digital', { digitalUse: !digitalOn(card) }, 'The card is updated.')" />
                      Use it online
                    </label>
                  </li>
                }
              </ul>
              <label>
                Add a gift card: the number on the card
                <input class="form-control" name="cardToken" [(ngModel)]="cardToken" autocomplete="off" spellcheck="false" />
              </label>
              <button class="btn btn-secondary" type="button" [disabled]="busy() || !cardToken.trim()" (click)="claimCard()">Add the card</button>
            </div>
          }

          @for (note of w.notes ?? []; track $index) {
            <p class="casi-wallet-muted">{{ note }}</p>
          }
        }
      }
    </section>
  `,
})
export class CasiMyWalletComponent implements OnInit {
  private readonly http = inject(HttpClient);
  private readonly occ = inject(OccEndpointsService);
  private readonly userIdService = inject(UserIdService);
  private readonly messages = inject(GlobalMessageService);

  readonly consentLabels = CONSENT_LABELS;
  readonly label = words;
  readonly enc = encodeURIComponent;

  readonly wallet = signal<Wallet | null>(null);
  readonly features = computed<LoyaltyFeature[]>(() => this.wallet()?.features ?? []);
  readonly loading = signal(false);
  readonly busy = signal(false);
  readonly failure = signal<string | null>(null);
  readonly code = signal<string | null>(null);

  giftTo = '';
  giftPoints = 0;
  giftReason = '';
  groupName = '';
  groupMember = '';
  cardToken = '';

  ngOnInit(): void {
    this.load();
  }

  has(feature: LoyaltyFeature): boolean {
    return this.features().includes(feature);
  }

  pending(amount: string): boolean {
    return Number(amount) > 0;
  }

  digitalOn(card: GiftCard): boolean {
    return /^(ENABLED|ACTIVE|ON|TRUE)$/i.test(card.digital ?? '');
  }

  consentBody(id: string, granted: boolean): Record<string, boolean> {
    return { [id]: granted };
  }

  load(): void {
    this.loading.set(true);
    this.url()
      .pipe(switchMap((url) => this.http.get<Wallet>(url)))
      .subscribe({
        next: (wallet) => {
          this.loading.set(false);
          this.failure.set(null);
          this.wallet.set(wallet);
        },
        error: (e) => {
          this.loading.set(false);
          this.failure.set(errorMessage(e, 'Your wallet could not be loaded. Please try again later.'));
        },
      });
  }

  /** One change; the answer is the wallet as it is afterwards. */
  act(method: 'POST' | 'PUT' | 'DELETE', path: string, body: unknown, done: string, after?: () => void): void {
    this.busy.set(true);
    this.url(path)
      .pipe(switchMap((url) => this.http.request<Wallet>(method, url, { body: body ?? undefined })))
      .subscribe({
        next: (wallet) => {
          this.busy.set(false);
          this.wallet.set(wallet);
          this.messages.add(done, GlobalMessageType.MSG_TYPE_CONFIRMATION);
          after?.();
        },
        error: (e) => {
          this.busy.set(false);
          this.messages.add(errorMessage(e, 'That did not work. Please try again later.'), GlobalMessageType.MSG_TYPE_ERROR);
        },
      });
  }

  issueCode(promotionId: string): void {
    this.busy.set(true);
    this.url('promotions/' + encodeURIComponent(promotionId) + '/codes')
      .pipe(switchMap((url) => this.http.post<{ code: string; wallet: Wallet }>(url, null)))
      .subscribe({
        next: (issued) => {
          this.busy.set(false);
          this.code.set(issued.code);
          this.wallet.set(issued.wallet);
        },
        error: (e) => {
          this.busy.set(false);
          this.messages.add(errorMessage(e, 'No code could be issued.'), GlobalMessageType.MSG_TYPE_ERROR);
        },
      });
  }

  gift(): void {
    const body = { memberNumber: this.giftTo.trim(), points: this.giftPoints, reason: this.giftReason.trim() };
    this.act('POST', 'gifts', body, `${this.giftPoints} points are on their way to member ${body.memberNumber}.`, () => {
      this.giftTo = '';
      this.giftPoints = 0;
      this.giftReason = '';
    });
  }

  createGroup(): void {
    this.act('POST', 'group', { name: this.groupName.trim() }, 'Your group is ready.', () => (this.groupName = ''));
  }

  addMember(): void {
    const memberNumber = this.groupMember.trim();
    this.act('POST', 'group/members', { memberNumber }, `Member ${memberNumber} is in your group.`, () => (this.groupMember = ''));
  }

  claimCard(): void {
    this.act('POST', 'giftcards', { token: this.cardToken.trim() }, 'The gift card is in your wallet.', () => (this.cardToken = ''));
  }

  /** users/{userId}/casiloyalty, plus a sub-path whose segments the caller has already encoded. */
  private url(path = ''): Observable<string> {
    return this.userIdService.takeUserId(true).pipe(
      take(1),
      map((userId) => this.occ.buildUrl('casiLoyalty', { urlParams: { userId } }) + (path ? '/' + path : '')),
    );
  }
}
