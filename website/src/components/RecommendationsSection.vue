<template>
  <section class="section-y" id="recommendations">
    <div class="container">
      <div class="section-header reveal" v-reveal>
        <h2 class="section-header__title">{{ copy.site.recommendations.title }}</h2>
      </div>

      <div class="recommendations-grid">
        <a
          v-for="recommendation in recommendations"
          :key="recommendation.href"
          :href="recommendation.href"
          target="_blank"
          rel="noopener noreferrer"
          class="recommendation-card reveal"
          v-reveal
          :style="{ '--delay': recommendation.delay }"
        >
          <div class="recommendation-card__top">
            <div class="recommendation-card__head">
              <span class="recommendation-card__name">{{ recommendation.name }}</span>
              <span class="recommendation-card__tag">{{ recommendation.tag }}</span>
            </div>
            <p class="recommendation-card__desc" v-html="recommendation.desc"></p>
          </div>
          <span class="recommendation-card__link">
            {{ recommendation.linkText }} <i class="ri-arrow-right-up-line"></i>
          </span>
        </a>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed } from "vue";
import { useLocale } from "../composables/useLocale.js";

const { copy } = useLocale();

const recommendations = computed(() => [
  { id: "qiniu", href: "https://s.qiniu.com/vUryau", delay: "0.1s" }
].map((recommendation) => ({ ...recommendation, ...copy.value.site.recommendations.items[recommendation.id] })));
</script>
