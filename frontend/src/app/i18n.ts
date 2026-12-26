import { Pipe, PipeTransform, signal } from '@angular/core';

// Hindi for the staff screens. Owner screens are English only.
const HI: Record<string, string> = {
  'Username': 'यूज़रनेम',
  'Password': 'पासवर्ड',
  'Log in': 'लॉग इन करें',
  'Attendance and salary for your team': 'आपकी टीम की हाज़िरी और वेतन',
  'Log in to your account': 'अपने खाते में लॉग इन करें',
  'Create the owner account': 'मालिक का खाता बनाएँ',
  'Create account': 'खाता बनाएँ',
  'Show': 'दिखाएँ',
  'Hide': 'छिपाएँ',
  'First time here. This account runs the business: use 8 or more characters for the password. Staff get their own logins from you later.':
    'पहली बार। यह खाता कारोबार चलाता है: पासवर्ड में 8 या ज़्यादा अक्षर रखें। स्टाफ़ को उनके लॉगिन आप बाद में देंगे।',
  'Forgot your password? Staff: ask the owner for a new one. Owner: reset it on the server computer.':
    'पासवर्ड भूल गए? स्टाफ़: मालिक से नया पासवर्ड माँगें। मालिक: सर्वर कंप्यूटर पर रीसेट करें।',
  'Log out': 'लॉग आउट',
  'Not checked in': 'चेक-इन नहीं किया',
  'Waiting for owner approval': 'मालिक की मंज़ूरी का इंतज़ार है',
  'Checked in at': 'चेक-इन का समय',
  'Checked out at': 'चेक-आउट का समय',
  'Marked': 'दर्ज',
  'Present': 'उपस्थित',
  'Late': 'देर से',
  'Half': 'आधा दिन',
  'Absent': 'अनुपस्थित',
  'Leave': 'छुट्टी',
  'Selfie (required)': 'सेल्फ़ी (ज़रूरी)',
  'Check in': 'चेक-इन करें',
  'Check out': 'चेक-आउट करें',
  'Check out now?': 'अभी चेक-आउट करें?',
  'Take a selfie first': 'पहले सेल्फ़ी लें',
  'That file is not a photo': 'यह फ़ाइल फ़ोटो नहीं है',
  'Checking location…': 'लोकेशन जाँची जा रही है…',
  'Checked in': 'चेक-इन हो गया',
  'Checked out': 'चेक-आउट हो गया',
  'Sent to owner for approval': 'मंज़ूरी के लिए मालिक को भेजा गया',
  'My payslips': 'मेरी वेतन पर्चियाँ',
  'No payslips yet.': 'अभी कोई वेतन पर्ची नहीं है।',
  'Download PDF': 'PDF डाउनलोड करें',
  'Base': 'मूल वेतन',
  'OT': 'ओवरटाइम',
  'Bonus': 'बोनस',
  'Fine': 'जुर्माना',
  'Deduction': 'कटौती',
  'Advance': 'एडवांस',
  'Before you start': 'शुरू करने से पहले',
  'To record your attendance, this app saves a selfie, your location and the time whenever you check in or out. Your employer can see them.':
    'आपकी हाज़िरी दर्ज करने के लिए यह ऐप हर चेक-इन और चेक-आउट पर आपकी सेल्फ़ी, लोकेशन और समय सेव करता है। आपका नियोक्ता इन्हें देख सकता है।',
  'Selfies are deleted after {n} days.': 'सेल्फ़ी {n} दिन बाद हटा दी जाती हैं।',
  'I agree': 'मैं सहमत हूँ',
  'Password ': 'पासवर्ड ',
  'Current password': 'मौजूदा पासवर्ड',
  'New password': 'नया पासवर्ड',
  'Change password': 'पासवर्ड बदलें',
  'Password changed': 'पासवर्ड बदल गया',
  'PF': 'पीएफ़',
  'ESI': 'ईएसआई',
  'Tax': 'टैक्स',
  'Me': 'मैं',
  'Team': 'टीम',
  'Alerts': 'सूचनाएँ',
  'Mark as read': 'पढ़ा हुआ करें',
  'Leave approved': 'छुट्टी मंज़ूर',
  'Leave rejected': 'छुट्टी नामंज़ूर',
  'Check-in approved': 'चेक-इन मंज़ूर',
  'Check-in rejected': 'चेक-इन नामंज़ूर',
  'Salary paid': 'वेतन दिया गया',
  'Paid leave used this year': 'इस साल ली गई सवेतन छुट्टी',
  'From': 'से',
  'To': 'तक',
  'Reason': 'कारण',
  'Ask for leave': 'छुट्टी माँगें',
  'Leave request sent': 'छुट्टी का अनुरोध भेजा गया',
  'Cancel': 'रद्द करें',
  'PENDING': 'इंतज़ार में',
  'APPROVED': 'मंज़ूर',
  'REJECTED': 'नामंज़ूर',
};

export const lang = signal(localStorage.getItem('lang') === 'hi' ? 'hi' : 'en');

export function toggleLang() {
  lang.set(lang() === 'hi' ? 'en' : 'hi');
  localStorage.setItem('lang', lang());
}

export function t(text: string): string {
  return lang() === 'hi' ? HI[text] ?? text : text;
}

@Pipe({ name: 't', pure: false })
export class T implements PipeTransform {
  transform(text: string): string { return t(text); }
}
