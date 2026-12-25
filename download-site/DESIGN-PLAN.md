# Focus download site redesign

## Goals

- Give visitors an immediate answer to what Focus does, where it runs, and what to download.
- Demonstrate the product with the existing light-theme demo screenshots and concise explanations.
- Keep the deployment static. Serve the page and installer packages from the same frontend.

## Page structure

| Section | Design | Behavior |
| --- | --- | --- |
| Header | Compact Focus wordmark, section links, and a GitHub link | In-page links jump to product, downloads, and setup |
| Product overview | Two-column layout with a concise headline and a framed product preview | Download CTA jumps to platform choices. Screenshot controls support keyboard navigation and touch |
| Downloads | Three equal platform cards with consistent icons, requirements, and actions | Each card links to its prebuilt installer and selects its setup guide |
| Setup | A step-by-step instructions panel beside an operating-system selector | Changing the system updates requirements and steps. Linux commands can be copied |
| Footer | Focus branding and a documentation link | Documentation opens the repository README |

## Visual system

- Use white and cool-gray surfaces, deep navy text, and one blue accent for actions and selected controls.
- Use a large, compact hero heading, shorter line lengths for explanations, and consistent 12–16 px corner radii.
- Keep the screenshot prominent. Use a subtle frame around the actual UI and place descriptions directly underneath.
- At tablet widths, stack the overview before the carousel. At phone widths, stack download cards and keep the setup controls above the instructions.

## Implementation and checks

1. Rework the existing React sections and CSS around a shared page grid.
2. Keep the shadcn carousel and 3-second autoplay. Preserve hover and focus pause, reduced-motion behavior, and discoverable arrows on touch screens.
3. Keep relative installer links and all three same-origin packages.
4. Build the static output and check the product preview, platform links, and guide selection.
