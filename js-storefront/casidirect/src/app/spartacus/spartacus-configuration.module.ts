import { DOCUMENT } from '@angular/common';
import { inject, isDevMode, NgModule } from '@angular/core';
import { translationChunksConfig, translationsEn } from '@spartacus/assets';
import {
  FeaturesConfig,
  I18nConfig,
  OccConfig,
  provideConfig,
  provideConfigFactory,
  SiteContextConfig,
} from '@spartacus/core';
import {
  defaultCmsContentProviders,
  layoutConfigFactory,
  mediaConfig,
} from '@spartacus/storefront';

@NgModule({
  declarations: [],
  imports: [],
  providers: [
    provideConfigFactory(layoutConfigFactory),
    provideConfig(mediaConfig),
    ...defaultCmsContentProviders,
    provideConfig(<OccConfig>{
      backend: {
        occ: {
          //baseUrl: 'OCC_BACKEND_BASE_URL_VALUE',
          prefix: '/occ/v2/',
        },
      },
    }),
    // `npm start` only: the dev server proxies /occ and /medias (proxy.conf.mjs), so the API is on
    // the page's own origin. Deployed, CCv2 puts the real API host into index.html's meta tag.
    provideConfigFactory(() =>
      isDevMode() ? <OccConfig>{ backend: { occ: { baseUrl: inject(DOCUMENT).location.origin } } } : {},
    ),
    // CASI Direct, the consumer shop (site casidirect, B2C). Sign-in uses the site's own OAuth client
    // mobile_android_public_casidirect (set up by the "signin" data step), as the B2B CASI Shop does.
    provideConfig(<SiteContextConfig>{
      context: {
        currency: ['EUR'],
        language: ['en'],
        baseSite: ['casidirect'],
        urlParameters: ['baseSite', 'language', 'currency'],
      },
    }),
    provideConfig(<I18nConfig>{
      i18n: {
        resources: { en: translationsEn },
        chunks: translationChunksConfig,
        fallbackLang: 'en',
      },
    }),
    provideConfig(<FeaturesConfig>{
      features: {
        level: '221121.20',
      },
    }),
  ],
})
export class SpartacusConfigurationModule {}
