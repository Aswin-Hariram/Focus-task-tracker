import React, { useEffect, useState } from 'react';
import { Maximize, Pause, Play } from 'lucide-react';
import {
  Carousel, CarouselContent, CarouselItem, CarouselNext, CarouselPrevious,
} from '@/components/ui/carousel';

import { docsScreenshots } from './docsScreenshots';

const { dashboard, ...otherScreenshots } = docsScreenshots;
const screenshots = [...dashboard, ...Object.values(otherScreenshots).flat()];
const seenImages = new Set();
const features = screenshots.filter(({ src }) => {
  if (seenImages.has(src)) return false;
  seenImages.add(src);
  return true;
});

export default function FeatureCarousel() {
  const [api, setApi] = useState();
  const [selected, setSelected] = useState(0);
  const [isHovered, setHovered] = useState(false);
  const [hasFocus, setHasFocus] = useState(false);
  const [isPaused, setPaused] = useState(false);

  useEffect(() => {
    if (!api) return;
    const update = () => setSelected(api.selectedScrollSnap());
    update();
    api.on('select', update).on('reInit', update);
    return () => {
      api.off('select', update).off('reInit', update);
    };
  }, [api]);

  useEffect(() => {
    if (!api || isHovered || hasFocus || isPaused) return;
    const motion = window.matchMedia('(prefers-reduced-motion: reduce)');
    const timer = window.setInterval(() => {
      if (!motion.matches && !document.hidden) api.scrollNext();
    }, 4500);
    return () => window.clearInterval(timer);
  }, [api, isHovered, hasFocus, isPaused]);

  return (
    <Carousel
      className="feature-carousel"
      aria-label="Focus features"
      opts={{ loop: true }}
      setApi={setApi}
      onPointerEnter={(event) => {
        if (event.pointerType === 'mouse') setHovered(true);
      }}
      onPointerLeave={() => setHovered(false)}
      onFocus={() => setHasFocus(true)}
      onBlur={(event) => {
        if (!event.currentTarget.contains(event.relatedTarget)) setHasFocus(false);
      }}
    >
      <div className="feature-controls feature-controls-minimal">
        <div className="feature-dots" role="tablist" aria-label="Choose a feature screenshot">
          {features.map((feature, index) => {
            const active = index === selected;
            return (
              <button
                type="button"
                role="tab"
                id={`feature-tab-${index}`}
                aria-controls={`feature-panel-${index}`}
                aria-selected={active}
                aria-label={`Slide ${index + 1} of ${features.length}`}
                tabIndex={active ? 0 : -1}
                className={active ? 'feature-dot active' : 'feature-dot'}
                key={feature.src}
                onClick={() => api?.scrollTo(index)}
              />
            );
          })}
        </div>
        <div className="feature-controls-right">
          <span className="feature-counter" aria-live="polite">
            {selected + 1} / {features.length}
          </span>
          <button
            type="button"
            className="carousel-pause"
            aria-pressed={isPaused}
            aria-label={isPaused ? 'Resume feature slideshow' : 'Pause feature slideshow'}
            onClick={() => setPaused((paused) => !paused)}
          >
            {isPaused ? <Play size={14} aria-hidden="true" /> : <Pause size={14} aria-hidden="true" />}
          </button>
        </div>
      </div>
      <div className="feature-media">
        <CarouselContent className="ml-0">
          {features.map((feature, index) => {
            const { src: image, alt, caption } = feature;
            const active = index === selected;
            return (
              <CarouselItem
                className="pl-0"
                key={feature.src}
                id={`feature-panel-${index}`}
                role="tabpanel"
                aria-labelledby={`feature-tab-${index}`}
                aria-hidden={!active}
              >
                <figure className="feature-slide">
                  <div className="monitor-frame">
                    <a
                      className="feature-image"
                      href={image}
                      target="_blank"
                      rel="noopener noreferrer"
                      tabIndex={active ? 0 : -1}
                    >
                      <img src={image} width="1920" height="1205" alt={alt} loading={index === 0 ? undefined : 'lazy'} />
                      <span className="sr-only">Open full-size screenshot in a new tab</span>
                    </a>
                  </div>
                  <figcaption className="feature-caption feature-caption-minimal">
                    <p>{caption || alt}</p>
                    <a href={image} target="_blank" rel="noopener noreferrer" tabIndex={active ? 0 : -1}>
                      <Maximize size={14} aria-hidden="true" /> Full size
                      <span className="sr-only"> in a new tab</span>
                    </a>
                  </figcaption>
                </figure>
              </CarouselItem>
            );
          })}
        </CarouselContent>
        <div className="feature-navigation">
          <CarouselPrevious inline className="feature-arrow" aria-label="Previous feature" />
          <CarouselNext inline className="feature-arrow" aria-label="Next feature" />
        </div>
      </div>
    </Carousel>
  );
}
