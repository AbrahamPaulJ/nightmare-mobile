"""A plain made-up mug with a handle, cut out: only to see that the files load and the three flows run."""
from PIL import Image, ImageDraw
im = Image.new('RGBA', (768, 768)); d = ImageDraw.Draw(im)
d.ellipse((480, 280, 660, 520), outline=(150, 60, 40, 255), width=36); d.rounded_rectangle((190, 210, 540, 620), 50, fill=(200, 90, 60, 255)); d.ellipse((190, 170, 540, 260), fill=(235, 150, 120, 255)); d.ellipse((215, 185, 515, 245), fill=(90, 40, 30, 255))
im.save('mug.png')
