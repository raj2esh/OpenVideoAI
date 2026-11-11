"""Content for 'What happens if you fall into a black hole?': narration verbatim from the brief, shot prompts.
A leading '@' marks a shot featuring Alex (rendered image-to-video from an SDXL keyframe for a stable look)."""
STYLE = "photorealistic cinematic science documentary footage, realistic lighting, smooth slow camera movement, consistent color grading"
NEGATIVE = "cartoon, anime, text, letters, numbers, captions, watermark, logo, distorted face, blurry, low quality, deformed, extra limbs"
ALEX = "Astronaut Alex, a 32-year-old man with short brown hair and blue eyes, wearing a white futuristic astronaut suit and a transparent glass helmet"
KEYWORDS = ["gravitational lensing", "event horizon", "black hole", "tidal forces", "tidal force", "spaghettification", "supermassive", "general relativity", "redshifted",
            "singularity", "quantum gravity", "quantum physics", "gravity", "time"]

LONG = {"slug": "what_happens_if_you_fall_into_a_black_hole", "voice": "bm_george", "speed": 0.92, "aspect": "16:9", "res": "832x480", "fade": 0.6, "max_chars": 42, "scenes": [
 {"mood": "mystery", "sent": [
   "Imagine travelling through space when suddenly, you see something extraordinary.", "A gigantic black sphere surrounded by a glowing ring of fire.", "It is a black hole.",
   "One of the most mysterious objects in the universe.", "Its gravity is so powerful that even light cannot escape once it crosses a certain boundary.",
   "But what would happen if you actually fell into one?", "Would you be crushed instantly?", "Would time slow down?", "And could you ever return?",
   "Today, let's take an imaginary journey into a black hole."],
  "shots": ["enormous black hole floating in deep space, glowing orange and blue accretion disk rotating around it, background stars distorted by gravitational lensing, slow cinematic zoom toward it",
            "a small spacecraft drifting slowly toward a gigantic black sphere surrounded by a glowing ring of fire, wide-angle space photography",
            "@floating in space beside his spacecraft, looking toward a distant black hole with a glowing ring of fire, the glow reflected in his transparent helmet",
            "close view of a glowing orange and blue accretion disk swirling around a perfectly dark centre, detailed scientific visualization",
            "star field stretched into curved arcs around the silhouette of a black hole, realistic gravitational lensing",
            "@close-up of his face behind a transparent helmet, looking up in awe, orange light of the accretion disk reflected on the visor, shallow depth of field",
            "slow push-in toward a black hole against a dark galaxy backdrop, deep space ambience"]},
 {"mood": "drama", "sent": [
   "As Alex approaches the black hole, he notices something strange.", "The stars behind it appear bent and distorted.", "This is called gravitational lensing.",
   "The black hole's immense gravity bends the path of light travelling near it.", "The closer Alex gets, the more distorted the universe appears.",
   "He is now approaching a boundary known as the event horizon.", "And crossing this boundary changes everything."],
  "shots": ["@inside a detailed spacecraft cockpit looking through a large observation window, realistic reflections on the glass, a black hole glowing outside",
            "view through a spacecraft window, distant stars bending into curved arcs around a massive black hole, scientific gravitational lensing visualization",
            "wide exterior shot of a small spacecraft near a massive black hole with a glowing accretion disk, background galaxies warped into arcs",
            "@close-up of his face lit by the glow of the window, concerned expression, realistic reflections, spacecraft interior with subtle blinking lights",
            "light rays from distant stars curving around a black hole, thin glowing paths bent by gravity, dark space",
            "spacecraft control panel with soft amber lights, the black hole visible through the window behind it"]},
 {"mood": "deep", "sent": [
   "The event horizon is not a physical wall.", "It is a boundary beyond which escaping the black hole becomes impossible.", "Not even light can travel back out.",
   "For a sufficiently large black hole, Alex might cross this boundary without noticing anything unusual at that exact moment.", "But there is no turning back.",
   "To a distant observer, his image would appear increasingly delayed and redshifted, becoming fainter.",
   "From Alex's own perspective, however, his clock continues normally as he crosses the horizon."],
  "shots": ["@seen from behind, floating toward a softly glowing distortion in space around a black hole, slow tracking shot",
            "a subtle shimmering distortion of spacetime around a black hole, not a solid surface, light rays bending inward toward the dark centre",
            "@drifting past a faint glowing boundary in space, light curving inward around him, calm cinematic mood",
            "the glowing image of a tiny distant astronaut fading and turning deep red against a black void, redshift visualization",
            "lines of light spiralling inward toward the dark centre of a black hole, cinematic scientific visualization",
            "@looking calmly at his own gloved hand while falling through dark space lit by distant orange light, no sign of distress"]},
 {"mood": "drama", "sent": [
   "Now comes the terrifying part.", "As Alex falls deeper, gravity becomes stronger.", "But the gravitational pull on his feet may become much greater than the pull on his head.",
   "This difference is called tidal force.", "His body would begin stretching in one direction while being compressed from the sides.",
   "Scientists call this phenomenon spaghettification.", "In a small black hole, these forces could destroy an astronaut before reaching the event horizon.",
   "But in a supermassive black hole, the tidal forces at the horizon can be much weaker.", "The outcome depends on the black hole's mass."],
  "shots": ["educational 3D scientific visualization of a translucent human-shaped astronaut figure on a dark blue grid, stretching slightly lengthwise, gentle glowing force lines stronger at the feet",
            "slow rotation around a glowing translucent astronaut silhouette being gently elongated, clean scientific illustration, dark background",
            "small black hole with a tight bright accretion disk, intense gravity warping space, a tiny astronaut silhouette near it, scientific visualization",
            "enormous supermassive black hole filling the frame, calm smooth curvature of space around it, a tiny spacecraft far away for scale",
            "abstract visualization of a gravity gradient, glowing field lines converging toward a dark mass, getting denser toward the centre",
            "@floating in space with the black hole glowing behind him, steady and focused expression"]},
 {"mood": "calm", "sent": [
   "Here's something even more fascinating.", "Gravity affects time.", "According to Einstein's theory of general relativity, time passes differently in regions with different gravitational strengths.",
   "Imagine someone watching Alex from a very distant location.", "They would see his signals become increasingly delayed and redshifted as he approaches the event horizon.",
   "But Alex would experience his own time normally.", "He wouldn't feel his personal clock suddenly stopping.", "This is one of the strangest predictions of modern physics."],
  "shots": ["cinematic split screen, on the left a glowing circular dial without numbers inside a spacecraft near a black hole, on the right a second dial in calm distant space",
            "two glowing circular clock dials with no numerals, one ticking smoothly, the other visibly slower, spacetime grid warped between them",
            "distorted spacetime grid curving deeply around a black hole, a faint ripple of light travelling outward and stretching in wavelength",
            "@checking a wrist display inside the cockpit, calm and normal expression, black hole glowing beyond the window",
            "a distant observer in a small station in space watching a faint reddening spacecraft near a black hole through a window",
            "smooth camera transition between a bright nearby dial and a distant dial, soft blue light, abstract physics visualization"]},
 {"mood": "mystery", "sent": [
   "Deep inside the black hole lies another mystery.", "At the centre of an idealized classical black hole, general relativity predicts a singularity.",
   "A place where the equations suggest density and spacetime curvature become infinite.", "But scientists don't yet know what truly happens there.",
   "Our current theories of gravity and quantum physics are incomplete when combined under these extreme conditions.", "Perhaps a future theory of quantum gravity will reveal the answer.",
   "For now, the centre of a black hole remains one of the greatest mysteries in science."],
  "shots": ["abstract scientific visualization of the interior of a black hole, curved light paths and glowing spacetime geometry converging toward a central region of extreme distortion",
            "slow movement into a dark abstract gravitational environment, warped glowing grid lines bending toward a point of darkness",
            "swirling streams of light curving inward through a dark tunnel of warped geometry, mysterious and abstract",
            "an abstract nebula of curved light, deep violet and blue, spacetime lines stretching toward a central darkness",
            "deep dark space with faint curving filaments of light, an unknown glowing region at the centre, atmospheric and mysterious",
            "@tiny and silhouetted against vast curved glowing geometry, floating quietly"]},
 {"mood": "swell", "sent": [
   "So, could Alex ever escape?", "According to our current understanding of classical general relativity, once he crosses the event horizon, no signal can return to the outside universe.",
   "His journey has reached a point of no return.", "Black holes remind us how much we still don't understand about the universe.", "They are not simply cosmic monsters.",
   "They are laboratories where gravity, space and time behave in extraordinary ways.", "And perhaps the most fascinating thing about a black hole...",
   "Is that even today, scientists are still trying to understand what lies beyond its darkness."],
  "shots": ["the black hole seen from a great distance, a tiny spacecraft disappearing into the dark central region, glowing accretion disk",
            "@looking back over his shoulder toward distant stars, calm expression, the glow of the black hole on his helmet",
            "camera slowly pulling back from a black hole to reveal a vast spiral galaxy surrounding it, millions of stars",
            "the black hole silhouette against a star-filled universe, soft orange rim of the accretion disk, majestic and quiet",
            "wide view of a galaxy core with a distant black hole glowing, stars drifting slowly, emotional cinematic mood",
            "final beautiful cinematic view of a black hole against a star-filled universe, slow gentle push-back, golden light",
            "stars twinkling in deep space with a faint distant black hole ring of light, peaceful ending shot"]},
]}
SHORTS = []
