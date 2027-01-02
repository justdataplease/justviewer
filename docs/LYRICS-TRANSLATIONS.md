# Translated lyrics: the file format

DriveViewer shows a translation under each line of the lyrics. When a file with the translation is beside the song, the app
uses that file instead of Google's translator.

**The rule: the same file as the original, with only the words translated.**

## Name and place

The file sits in the same folder as the song. Its name is the name of the song, then the language, then the ending of the
lyrics:

| File | What it is |
|---|---|
| `01 Song.mp3` | the song |
| `01 Song.lrc` | the original lyrics |
| `01 Song.en.lrc` | the English translation |
| `01 Song.el.lrc` | the Greek translation |

The language is `en` or `el` (`gr` works too), as these are the two the app offers. Capital letters make no difference.

## Inside the file

`01 Song.lrc`:

```
[ar:Artist]
[ti:Song]
[offset:+100]
[00:12.40]Ο ήλιος βγήκε πάλι
[00:16.85]Κι εγώ σε περιμένω
[00:21.10][00:58.30]Oh yeah
[00:25.00]Στην ίδια τη γωνιά
```

`01 Song.en.lrc`:

```
[ar:Artist]
[ti:Song]
[offset:+100]
[00:12.40]The sun came out again
[00:16.85]And I am waiting for you
[00:21.10][00:58.30]Oh yeah
[00:25.00]On the very same corner
```

1. **Times stay exactly as they are.** The app puts a line under the original line with the same time. A time that is
   changed by even 0.01 seconds leaves that line without a translation.
2. **One line stays one line.** Don't join, split, move, add or leave out lines, and don't put the original next to the
   translation.
3. **Everything else is copied as it is:** `[ar:]`, `[ti:]`, `[offset:]`, lines with more than one time, and empty lines.
4. **A line that needs no translation is copied too.** When both lines are the same, the app shows it once.
5. **Only the lyrics:** no notes, no "Translation:" heading and no quotation marks or code marks around the text.
6. **UTF-8 text**, at most 1 MB.

Translate for the meaning of the whole song, not word by word, and keep each line short enough to read while it is sung.

## Other kinds of lyrics

- **SRT and WebVTT** (`01 Song.en.srt`, `01 Song.en.vtt`): the same rule. The time each text starts has to stay the same.
- **Plain text** (`01 Song.en.txt`): without times the app goes by the line number, so the file needs exactly as many lines
  as the original, with the empty lines in the same places. With a different number of lines the file isn't used.

## Checking a file

Refresh the music, open the song and choose the language behind the translate button. The translation shows at once, and the
"powered by Google Translate" mark is **not** there. If the mark is there, or the app asks to download a language, the file
wasn't used: check its name, its times and, in plain text, the number of lines.
