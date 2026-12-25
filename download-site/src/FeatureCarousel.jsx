import React, { useEffect, useState } from 'react';
import { Maximize, Pause, Play } from 'lucide-react';
import {
  Carousel, CarouselContent, CarouselItem, CarouselNext, CarouselPrevious,
} from '@/components/ui/carousel';

const features = [
  {
    id: 'dashboard',
    title: 'Dashboard',
    description: 'See what’s planned for today, what’s in progress, what you’ve finished, and what’s overdue. Use the calendar to review another day.',
    alt: 'Focus dashboard with a calendar, task totals, and today’s task list.',
  },
  {
    id: 'board',
    title: 'Daily board',
    description: 'Plan by date, filter by category, and move tasks through Yet to start, In progress, and Completed as you work.',
    alt: 'Focus Daily board showing sample task cards in three Kanban columns.',
  },
  {
    id: 'tasks',
    title: 'Tasks',
    description: 'Manage work in a searchable list. Filter by status and category, review priorities and due dates, and open a task to edit its details.',
    alt: 'Focus Tasks page with filters and a populated task list.',
  },
  {
    id: 'progress',
    title: 'Progress timeline',
    description: 'Record updates and reminders, track work sessions with the task timer, and keep notes, files, and reference links with the task.',
    alt: 'Focus task details showing a progress update, task timer, and notes and resources panel.',
  },
  {
    id: 'history',
    title: 'History',
    description: 'Review past tasks, status changes, and progress updates. Search the activity timeline or narrow it by date and category.',
    alt: 'Focus History page showing recent sample task activity and its progress timeline.',
  },
  {
    id: 'categories',
    title: 'Categories',
    description: 'Group tasks by project or area of work. Give each category a recognizable color and icon, and use it to filter your tasks and daily board.',
    alt: 'Focus Categories page showing six color-coded categories in the demo workspace.',
  },
  {
    id: 'leave-work',
    title: 'Leave and Work',
    description: 'Track office days and work-from-home days, request leave, and check your leave balance. Review daily work logs on the calendar or export a date range as a PDF.',
    alt: 'Focus Leave and Work Management overview with a monthly calendar, work location totals, and leave balances.',
  },
  {
    id: 'analytics',
    title: 'Analytics',
    description: 'Choose a date range to review completed tasks, activity, and time worked. See how tasks break down by status and where your time goes by category.',
    alt: 'Focus Analytics overview with activity totals and a task status chart.',
  },
];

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
                id={`feature-tab-${feature.id}`}
                aria-controls={`feature-panel-${feature.id}`}
                aria-selected={active}
                aria-label={`Slide ${index + 1} of ${features.length}`}
                tabIndex={active ? 0 : -1}
                className={active ? 'feature-dot active' : 'feature-dot'}
                key={feature.id}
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
            const image = `./features/${feature.id}-demo.jpg`;
            const active = index === selected;
            return (
              <CarouselItem
                className="pl-0"
                key={feature.id}
                id={`feature-panel-${feature.id}`}
                role="tabpanel"
                aria-labelledby={`feature-tab-${feature.id}`}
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
                      <img src={image} width="1920" height="1205" alt={feature.alt} />
                      <span className="sr-only">Open full-size screenshot in a new tab</span>
                    </a>
                  </div>
                  <figcaption className="feature-caption feature-caption-minimal">
                    <p>{feature.description}</p>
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
